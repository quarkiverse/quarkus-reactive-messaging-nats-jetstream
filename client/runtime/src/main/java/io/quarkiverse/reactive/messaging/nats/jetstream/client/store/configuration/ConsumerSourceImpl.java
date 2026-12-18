package io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.ConsumerSource;
import lombok.Builder;

/**
 * @deprecated unused; key-value and object store configuration use
 *             {@link io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.ConsumerSourceImpl}.
 */
@Deprecated(since = "4.0.3", forRemoval = true)
@Builder
public record ConsumerSourceImpl(@NonNull String name, @NonNull String deliverSubject) implements ConsumerSource {
}
