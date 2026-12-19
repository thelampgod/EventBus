package com.github.thelampgod.eventbus;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EventBusTest {
    static class Ping extends Event {}

    static class Pong extends Event {}

    static class Counter {
        int pings;
        int pongs;

        @Subscriber
        public void onPing(Ping e) {
            pings++;
        }

        @Subscriber
        private void onPong(Pong e) {
            pongs++;
        }

        public void notASubscriber(Ping e) {
            pings += 100;
        }
    }

    @Test
    void deliversToMatchingSubscribersIncludingPrivateOnes() {
        EventBus bus = new EventBus();
        Counter counter = new Counter();
        bus.register(counter);

        bus.post(new Ping());
        bus.post(new Ping());
        bus.post(new Pong());

        assertEquals(2, counter.pings);
        assertEquals(1, counter.pongs);
    }

    @Test
    void unregisterStopsDelivery() {
        EventBus bus = new EventBus();
        Counter counter = new Counter();
        bus.register(counter);
        bus.post(new Ping());
        bus.unregister(counter);
        bus.post(new Ping());

        assertEquals(1, counter.pings);
        assertFalse(bus.isRegistered(counter));
    }

    @Test
    void registeringTwiceDeliversOnce() {
        EventBus bus = new EventBus();
        Counter counter = new Counter();
        bus.register(counter);
        bus.register(counter);
        bus.post(new Ping());

        assertEquals(1, counter.pings);
    }

    @Test
    void handlerErrorsGoToErrorHandlerAndOthersStillRun() {
        List<String> errors = new ArrayList<>();
        EventBus bus = new EventBus((error, event, handler) ->
                errors.add(error.getMessage() + " in " + handler.getName() + " for " + event.getClass().getSimpleName()));
        Counter counter = new Counter();
        bus.register(new Object() {
            @Subscriber
            public void boom(Ping e) {
                throw new IllegalStateException("boom");
            }
        });
        bus.register(counter);

        bus.post(new Ping());

        assertEquals(List.of("boom in boom for Ping"), errors);
        assertEquals(1, counter.pings);
    }
}
