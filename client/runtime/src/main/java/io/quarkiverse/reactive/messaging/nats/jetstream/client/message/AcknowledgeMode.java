package io.quarkiverse.reactive.messaging.nats.jetstream.client.message;

/**
 * How a received message is acknowledged. Pass it as an item of the acknowledgement metadata of
 * {@link Message#ack(Metadata)}; without one, a message is acknowledged {@link #SYNC synchronously}.
 */
public enum AcknowledgeMode {
    /**
     * The acknowledgement completes once the server has confirmed it, so a completed acknowledgement means the
     * message will not be redelivered. This costs one round trip to the server per message.
     */
    SYNC,
    /**
     * The acknowledgement completes once it has been handed to the connection, without waiting for the server to
     * confirm it (fire-and-forget). A lost acknowledgement makes the server redeliver the message.
     */
    ASYNC
}
