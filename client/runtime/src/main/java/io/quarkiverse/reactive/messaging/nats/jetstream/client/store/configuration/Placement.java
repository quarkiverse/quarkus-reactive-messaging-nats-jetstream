package io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.NonNull;

/**
 * Represents a placement configuration for streams in a NATS JetStream context.
 * The placement configuration specifies directives such as the cluster to use
 * and any server tags required for the placement of replicas or data streams.
 * It is the stream {@link io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.Placement}, kept
 * as its own type for key-value and object store configuration.
 */
public interface Placement extends io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.Placement {

    /**
     * The desired cluster name to place the stream.
     *
     * @return The cluster name
     */
    @Override
    @NonNull
    Optional<String> cluster();

    /**
     * Tags required on servers hosting this stream
     *
     * @return the list of tags
     */
    @Override
    @NonNull
    List<String> tags();

}
