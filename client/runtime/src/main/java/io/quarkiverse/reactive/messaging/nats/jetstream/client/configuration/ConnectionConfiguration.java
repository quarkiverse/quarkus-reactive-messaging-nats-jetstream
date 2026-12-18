package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.NonNull;

import io.smallrye.config.WithDefault;
import io.smallrye.config.WithName;

public interface ConnectionConfiguration {

    /**
     * A list of URI's nats://{host}:{port} to use for establishing the initial connection to the NATS cluster.
     * A datasource without servers has no connection: the default datasource may be left unconfigured when an
     * application only uses named datasources.
     */
    @NonNull
    @WithName("servers")
    Optional<List<String>> configuredServers();

    /**
     * The servers to connect to, empty when none are configured.
     *
     * @return the configured servers, or an empty list
     */
    default @NonNull List<String> servers() {
        return configuredServers().orElse(List.of());
    }

    /**
     * The username to connect to the NATS server
     */
    @NonNull
    Optional<String> username();

    /**
     * The password to connect to the NATS server
     */
    @NonNull
    Optional<String> password();

    /**
     * The token to connect to the NATS server
     */
    @NonNull
    Optional<String> token();

    /**
     * The connection timeout
     */
    @NonNull
    Optional<Duration> timeout();

    /**
     * The maximum number of reconnect attempts after the connection to NATS is lost.
     * -1 means unlimited.
     */
    @WithDefault("-1")
    int maximumReconnects();

    /**
     * Not supported: setting it has no effect apart from a warning at startup. To receive the connection errors of a
     * datasource, provide an {@code io.nats.client.ErrorListener} CDI bean qualified with
     * {@code @io.smallrye.common.annotation.Identifier("<datasource>")}, where the default datasource is
     * {@code default}.
     *
     * @deprecated provide an {@code io.nats.client.ErrorListener} bean qualified with the datasource's identifier
     */
    @Deprecated(forRemoval = true)
    @NonNull
    Optional<String> errorListener();

    /**
     * The maximum time closing the client waits, at shutdown, for in-flight publishes and fetches to finish and for
     * the connection to drain before it is closed.
     */
    @WithDefault("10s")
    @NonNull
    Duration drainTimeout();

    /**
     * The size in bytes to make buffers for connections
     */
    @NonNull
    Optional<Integer> bufferSize();

    /**
     * The tls algorithm. Default is {@value "SunX509"}
     */
    @NonNull
    Optional<String> tlsAlgorithm();

    /**
     * The name of the TLS configuration (bucket) used for client authentication in the TLS registry.
     */
    Optional<String> tlsConfigurationName();

    /**
     * The path to the credentials file for creating an AuthHandler
     */
    @NonNull
    Optional<String> credentialPath();

    /**
     * Retrieves the optional inbox prefix used for communication.
     * The inbox prefix allows customization of the subscriber's inbox name.
     *
     * @return an {@link Optional} containing the inbox prefix if set, or an empty {@link Optional} if no prefix is defined
     */
    @NonNull
    Optional<String> inboxPrefix();
}
