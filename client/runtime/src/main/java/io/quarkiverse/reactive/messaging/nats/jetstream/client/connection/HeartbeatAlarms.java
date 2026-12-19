package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.NonNull;

import io.nats.client.Connection;
import io.nats.client.JetStreamSubscription;

/**
 * Routes the heartbeat alarms of a connection to the subscriptions they are about. jnats reports missed idle
 * heartbeats of a push subscription only to the connection's {@link io.nats.client.ErrorListener}, not to the
 * subscription itself, so each {@link io.quarkiverse.reactive.messaging.nats.jetstream.client.Client} wraps its error
 * listener with {@link #listener(ErrorListener)}, and push subscriptions that opt in {@link #register register} to be told
 * about
 * their own alarms. The alarm is still passed on to the wrapped listener.
 */
public final class HeartbeatAlarms {
    private final Map<JetStreamSubscription, Runnable> alarms = new ConcurrentHashMap<>();

    /**
     * @param delegate the listener receiving every error, heartbeat alarms included
     * @return a listener that also notifies the subscription a heartbeat alarm is about
     */
    public @NonNull ErrorListener listener(@NonNull ErrorListener delegate) {
        return new ErrorListenerAdapter(delegate) {
            @Override
            public void heartbeatAlarm(Connection conn, JetStreamSubscription sub, long lastStreamSequence,
                    long lastConsumerSequence) {
                super.heartbeatAlarm(conn, sub, lastStreamSequence, lastConsumerSequence);
                final var alarm = sub == null ? null : alarms.get(sub);
                if (alarm != null) {
                    alarm.run();
                }
            }
        };
    }

    /**
     * Runs the given action on each heartbeat alarm of the subscription, until the returned action is run.
     *
     * @param subscription the subscription
     * @param onAlarm the action to run on a heartbeat alarm, on a connection thread
     * @return the action that stops notifying the subscription
     */
    public @NonNull Runnable register(@NonNull JetStreamSubscription subscription, @NonNull Runnable onAlarm) {
        alarms.put(subscription, onAlarm);
        return () -> alarms.remove(subscription, onAlarm);
    }
}
