package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ErrorListener;
import io.quarkus.runtime.annotations.ConfigDocIgnore;
import io.smallrye.config.WithDefault;

/**
 * The configuration of the connection of a datasource. In configuration, it is mapped by
 * {@link ConnectionConfigurationProperties}.
 */
public interface ConnectionConfiguration {

    /**
     * A list of URI's nats://{host}:{port} to use for establishing the initial connection to the NATS cluster.
     *
     * @return the servers to connect to, empty when none are configured
     */
    // In configuration, ConnectionConfigurationProperties maps the servers property; documented there
    @ConfigDocIgnore
    @NonNull
    List<String> servers();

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
     * Not supported: always empty in configuration. To receive the connection errors of a datasource, provide an
     * {@code io.nats.client.ErrorListener} CDI bean qualified with
     * {@code @io.smallrye.common.annotation.Identifier("<datasource>")}, where the default datasource is
     * {@code default}.
     *
     * @return the error listener
     * @deprecated provide an {@code io.nats.client.ErrorListener} bean qualified with the datasource's identifier
     */
    // In configuration, ConnectionConfigurationProperties maps the error-listener property; documented there
    @ConfigDocIgnore
    @Deprecated(since = "4.0.3", forRemoval = true)
    @NonNull
    Optional<ErrorListener> errorListener();

    /**
     * The maximum time closing the client waits, at shutdown, for in-flight publishes and fetches to finish and for
     * the connection to drain before it is closed.
     *
     * @return the drain timeout, 10 seconds unless overridden
     */
    // In configuration, ConnectionConfigurationProperties maps the drain-timeout property; documented there
    @ConfigDocIgnore
    default @NonNull Duration drainTimeout() {
        return io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ConnectionConfiguration.DEFAULT_DRAIN_TIMEOUT;
    }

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
