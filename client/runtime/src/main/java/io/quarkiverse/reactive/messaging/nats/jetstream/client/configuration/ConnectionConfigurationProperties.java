package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ErrorListener;
import io.smallrye.config.WithDefault;
import io.smallrye.config.WithName;

/**
 * The configuration of the connection of a datasource in {@code application.properties}. Its servers are optional, so
 * that the default datasource can be left without a connection, and its deprecated error listener is read as a plain
 * value, while {@link ConnectionConfiguration} keeps the methods that other implementations implement.
 */
public interface ConnectionConfigurationProperties extends ConnectionConfiguration {

    /**
     * A list of URI's nats://{host}:{port} to use for establishing the initial connection to the NATS cluster.
     * A datasource without servers has no connection: the default datasource may be left unconfigured when an
     * application only uses named datasources.
     *
     * @return the configured servers, empty when none are configured
     */
    @NonNull
    @WithName("servers")
    Optional<List<String>> configuredServers();

    @Override
    default @NonNull List<String> servers() {
        return configuredServers().orElse(List.of());
    }

    /**
     * Not supported: setting it has no effect apart from a warning at startup. To receive the connection errors of a
     * datasource, provide an {@code io.nats.client.ErrorListener} CDI bean qualified with
     * {@code @io.smallrye.common.annotation.Identifier("<datasource>")}, where the default datasource is
     * {@code default}.
     *
     * @return the configured value, only used to warn that it has no effect
     * @deprecated provide an {@code io.nats.client.ErrorListener} bean qualified with the datasource's identifier
     */
    @Deprecated(since = "4.0.3", forRemoval = true)
    @NonNull
    @WithName("error-listener")
    Optional<String> configuredErrorListener();

    @SuppressWarnings("removal")
    @Override
    @Deprecated(since = "4.0.3", forRemoval = true)
    default @NonNull Optional<ErrorListener> errorListener() {
        return Optional.empty();
    }

    /**
     * The maximum time closing the client waits, at shutdown, for in-flight publishes and fetches to finish and for
     * the connection to drain before it is closed.
     */
    @Override
    @WithDefault("10s")
    @NonNull
    Duration drainTimeout();
}
