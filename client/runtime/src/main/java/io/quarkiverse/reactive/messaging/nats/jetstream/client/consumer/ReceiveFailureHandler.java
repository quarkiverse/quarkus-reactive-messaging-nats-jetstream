package io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;

/**
 * Decides what happens to a received message that cannot be delivered to the application, because its payload cannot
 * be deserialized or the payload type named by its type header is not allowed or cannot be loaded (the failure is then
 * a {@link PayloadTypeException}). The message is dropped from the receive stream in any case, and the stream goes on
 * with the next message. Unless a receive is given a handler, both kinds of messages are terminated, so that they are
 * not redelivered. The connector's incoming channels pass a handler that applies the channel's failure strategy to a
 * message with a {@link PayloadTypeException}.
 */
@FunctionalInterface
public interface ReceiveFailureHandler {

    /**
     * Handles a message that cannot be delivered. Called on the receiving thread, so it must not block; the message
     * should be acknowledged, nacked or terminated, or it is redelivered after the consumer's ack wait. A failure thrown
     * by the handler is logged.
     *
     * @param message the received message, with its raw payload; must not be null
     * @param failure why the message cannot be delivered; must not be null
     */
    void handle(@NonNull Message<byte[]> message, @NonNull Throwable failure);

    /**
     * Called by a pull {@code subscribe} each time a pull completed without error, also when it returned no messages,
     * which shows that the subscription is healthy. Called on the receiving thread, so it must not block. Does nothing
     * by default.
     */
    default void pulled() {
    }
}
