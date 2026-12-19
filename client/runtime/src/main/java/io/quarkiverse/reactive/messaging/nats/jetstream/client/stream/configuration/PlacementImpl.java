package io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.NonNull;

import lombok.Builder;

/**
 * A placement read from the server. It serves as both the stream and the store placement type.
 */
@Builder
public record PlacementImpl(@NonNull Optional<String> cluster, @NonNull List<String> tags)
        implements
            Placement,
            io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.Placement {
}
