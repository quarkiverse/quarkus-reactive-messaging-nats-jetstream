package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;
import io.smallrye.config.WithName;

/**
 * The configuration of a stream in {@code application.properties}. Its subjects are optional, so that a mirror stream,
 * which has none, can be configured, while {@link StreamConfiguration#subjects()} stays the method that other
 * implementations of {@link StreamConfiguration} implement.
 */
public interface StreamConfigurationProperties extends StreamConfiguration {

    /**
     * The subjects of the stream. A mirror stream has no subjects, so they are optional.
     *
     * @return the configured subjects of the stream, empty when none are configured.
     */
    @NonNull
    @WithName("subjects")
    Optional<Set<String>> configuredSubjects();

    /**
     * Gets the subjects for this stream configuration.
     *
     * @return the configured subjects of the stream, or an empty set when none are configured.
     */
    @Override
    default @NonNull Set<String> subjects() {
        return configuredSubjects().orElse(Set.of());
    }
}
