package io.quarkiverse.reactive.messaging.nats.jetstream.connector.message;

import java.util.concurrent.CompletionStage;

import org.jspecify.annotations.NonNull;

/**
 * Metadata of a message received on an incoming channel, giving control over its delivery beyond ack and nack. Get it
 * with {@code message.getMetadata(IncomingMessageMetadata.class)}, or as a parameter of an {@code @Incoming} method
 * after the payload.
 */
public interface IncomingMessageMetadata {

    /**
     * Terminates the message: the server stops redelivering it, whatever the channel's failure strategy. A later ack
     * or nack of the message has no effect.
     *
     * @return a stage completed when the message is terminated
     */
    @NonNull
    CompletionStage<Void> term();

    /**
     * Terminates the message, see {@link #term()}.
     *
     * @param reason the reason, which ends the message's processing span as an error; must not be null
     * @return a stage completed when the message is terminated
     */
    @NonNull
    CompletionStage<Void> term(@NonNull Throwable reason);

    /**
     * Reports that the message is still being processed: the server restarts the consumer's acknowledgement wait for
     * it, so that it is not redelivered while a long processing goes on. Call it again before each ack wait elapses.
     *
     * @return a stage completed when the progress is reported
     */
    @NonNull
    CompletionStage<Void> inProgress();
}
