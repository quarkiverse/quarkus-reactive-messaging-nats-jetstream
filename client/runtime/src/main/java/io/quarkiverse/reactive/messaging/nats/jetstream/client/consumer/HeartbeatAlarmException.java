package io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer;

/**
 * Fails a push subscription whose consumer has an idle heartbeat when its heartbeats are missed: the consumer stopped
 * delivering, for example because the server removed it while the connection was down. Reported as the cause of a
 * {@link SubscriptionException}.
 */
public class HeartbeatAlarmException extends RuntimeException {

    public HeartbeatAlarmException(String stream, String consumer) {
        super(String.format("Missed the idle heartbeats of push consumer '%s' on stream '%s'", consumer, stream));
    }
}
