package io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration;

import java.time.Duration;
import java.util.Optional;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.AcknowledgeMode;
import lombok.Builder;

@Builder
public record ConsumerChannelConfigurationImpl(@NonNull String name,
        @NonNull String stream,
        @NonNull Optional<Duration> retryBackoff,
        @NonNull Optional<String> datasource,
        @NonNull Optional<String> consumer,
        @NonNull Optional<Class<?>> payloadType,
        @NonNull Integer batchSize,
        @NonNull Duration timeout,
        @NonNull Optional<Duration> retryMaxBackoff,
        @NonNull AcknowledgeMode ackMode,
        @NonNull FailureStrategy failureStrategy) implements ConsumerChannelConfiguration {

    /**
     * Defaults the settings added after 4.0.2, so that a builder or constructor call written for 4.0.2 keeps working.
     */
    public ConsumerChannelConfigurationImpl {
        if (retryMaxBackoff == null) {
            retryMaxBackoff = Optional.empty();
        }
        if (ackMode == null) {
            ackMode = AcknowledgeMode.SYNC;
        }
        if (failureStrategy == null) {
            failureStrategy = FailureStrategy.NAK;
        }
    }

    public ConsumerChannelConfigurationImpl(@NonNull String name,
            @NonNull String stream,
            @NonNull Optional<Duration> retryBackoff,
            @NonNull Optional<String> datasource,
            @NonNull Optional<String> consumer,
            @NonNull Optional<Class<?>> payloadType,
            @NonNull Integer batchSize,
            @NonNull Duration timeout) {
        this(name, stream, retryBackoff, datasource, consumer, payloadType, batchSize, timeout, Optional.empty(),
                AcknowledgeMode.SYNC, FailureStrategy.NAK);
    }
}
