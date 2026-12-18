package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ErrorListener;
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
     * The classname for the error listener
     */
    @NonNull
    Optional<ErrorListener> errorListener();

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
