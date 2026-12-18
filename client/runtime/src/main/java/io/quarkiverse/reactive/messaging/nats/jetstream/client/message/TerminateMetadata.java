package io.quarkiverse.reactive.messaging.nats.jetstream.client.message;

import java.time.Duration;
import java.util.Optional;

import org.jspecify.annotations.NonNull;

/**
 * Makes a nack terminate the message, see {@link NotAcknowledgeMetadata#terminate()}.
 */
record TerminateMetadata() implements NotAcknowledgeMetadata {
    static final TerminateMetadata INSTANCE = new TerminateMetadata();

    @Override
    public @NonNull Optional<Duration> withDelay() {
        return Optional.empty();
    }

    @Override
    public boolean terminates() {
        return true;
    }
}
