package com.github.thelampgod.eventbus;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class EventBus {
    private static final MethodType HANDLER_TYPE = MethodType.methodType(void.class, Event.class);
    private static final Handler[] NO_HANDLERS = new Handler[0];

    private final ErrorHandler errorHandler;

    private final Map<Class<?>, Handler[]> handlers = new ConcurrentHashMap<>();
    private final Map<Object, List<Handler>> subscribers = new IdentityHashMap<>();

    public EventBus() {
        this(EventBus::logError);
    }

    public EventBus(ErrorHandler errorHandler) {
        this.errorHandler = Objects.requireNonNull(errorHandler, "errorHandler");
    }

    public void post(Event event) {
        final Handler[] targets = handlers.getOrDefault(event.getClass(), NO_HANDLERS);
        for (Handler handler : targets) {
            try {
                handler.invoker.invokeExact(event);
            } catch (Throwable th) {
                errorHandler.handle(th, event, handler.method);
            }
        }
    }

    public synchronized void register(Object obj) {
        if (subscribers.containsKey(obj)) return;

        final List<Handler> added = new ArrayList<>();
        for (Method method : findSubscriberMethods(obj.getClass())) {
            added.add(createHandler(obj, method));
        }
        subscribers.put(obj, added);

        for (Handler handler : added) {
            handlers.merge(handler.eventType, new Handler[]{handler}, EventBus::concat);
        }
    }

    public synchronized void unregister(Object obj) {
        final List<Handler> removed = subscribers.remove(obj);
        if (removed == null) return;

        for (Handler handler : removed) {
            handlers.computeIfPresent(handler.eventType, (type, current) -> {
                final Handler[] remaining = Arrays.stream(current)
                        .filter(h -> h != handler)
                        .toArray(Handler[]::new);
                return remaining.length == 0 ? null : remaining;
            });
        }
    }

    public synchronized boolean isRegistered(Object obj) {
        return subscribers.containsKey(obj);
    }

    /**
     * Finds the {@link Subscriber} methods of {@code clazz} and its superclasses. When a subclass overrides an
     * annotated method, only the override is kept, so the handler is not invoked twice.
     */
    private static List<Method> findSubscriberMethods(Class<?> clazz) {
        final List<Method> found = new ArrayList<>();
        final Set<String> seen = new HashSet<>();

        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                if (method.isBridge() || method.isSynthetic()) continue;
                final String owner = Modifier.isPrivate(method.getModifiers()) ? c.getName() + "#" : "";
                final String signature = owner + method.getName() + Arrays.toString(method.getParameterTypes());
                if (!seen.add(signature)) continue;
                if (method.isAnnotationPresent(Subscriber.class)) {
                    validate(method);
                    found.add(method);
                }
            }
        }
        return found;
    }

    private static void validate(Method method) {
        if (Modifier.isStatic(method.getModifiers())) {
            throw new IllegalArgumentException("@Subscriber method must not be static: " + method);
        }
        if (method.getParameterCount() != 1 || !Event.class.isAssignableFrom(method.getParameterTypes()[0])) {
            throw new IllegalArgumentException("@Subscriber method must take exactly one Event parameter: " + method);
        }
    }

    private static Handler createHandler(Object subscriber, Method method) {
        try {
            method.setAccessible(true);
            final MethodHandle invoker = MethodHandles.lookup()
                    .unreflect(method)
                    .bindTo(subscriber)
                    .asType(HANDLER_TYPE);
            return new Handler(method.getParameterTypes()[0], invoker, method);
        } catch (IllegalAccessException e) {
            throw new IllegalArgumentException("Cannot access @Subscriber method " + method, e);
        }
    }

    private static void logError(Throwable error, Event event, Method handler) {
        System.getLogger(EventBus.class.getName()).log(System.Logger.Level.ERROR,
                describe(handler) + " threw while handling " + event.getClass().getName(), error);
    }

    public static String describe(Method handler) {
        return handler.getDeclaringClass().getName() + "#" + handler.getName();
    }

    private static Handler[] concat(Handler[] current, Handler[] added) {
        final Handler[] result = Arrays.copyOf(current, current.length + added.length);
        System.arraycopy(added, 0, result, current.length, added.length);
        return result;
    }

    private record Handler(Class<?> eventType, MethodHandle invoker, Method method) {
        @Override
        public String toString() {
            return describe(method);
        }
    }

    @FunctionalInterface
    public interface ErrorHandler {
        /**
         * @param error   what the handler threw
         * @param event   the event being delivered
         * @param handler the {@link Subscriber} method that threw
         */
        void handle(Throwable error, Event event, Method handler);
    }
}
