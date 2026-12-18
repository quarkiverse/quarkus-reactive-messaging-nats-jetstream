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
