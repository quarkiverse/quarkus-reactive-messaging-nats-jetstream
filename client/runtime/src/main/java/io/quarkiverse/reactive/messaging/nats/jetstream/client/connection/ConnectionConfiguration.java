package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import javax.net.ssl.SSLContext;

import org.jspecify.annotations.NonNull;

import io.smallrye.config.WithDefault;

public interface ConnectionConfiguration {
    /** The drain timeout used when none is configured. */
    Duration DEFAULT_DRAIN_TIMEOUT = Duration.ofSeconds(10);

    /**
     * A list of URI's nats://{host}:{port} to use for establishing the initial connection to the NATS cluster.
     *
     * @return the list of servers
     */
    @NonNull
    List<String> servers();

    /**
     * The username to connect to the NATS server
     *
     * @return the username
     */
    @NonNull
    Optional<String> username();

    /**
     * The password to connect to the NATS server
     *
     * @return the password
     */
    @NonNull
    Optional<String> password();

    /**
     * The token to connect to the NATS server
     *
     * @return the token
     */
    @NonNull
    Optional<String> token();

    /**
     * The connection timeout
     *
     * @return the connection timeout
     */
    @NonNull
    Optional<Duration> timeout();

    /**
     * The maximum number of reconnect attempts after the connection to NATS is lost.
     * -1 means unlimited.
     *
     * @return the maximum number of reconnect attempts
     */
    @WithDefault("-1")
    int maximumReconnects();

    /**
     * The listener receiving the errors of the connection. When empty, errors are logged.
     *
     * @return the error listener
     */
    @NonNull
    Optional<ErrorListener> errorListener();

    /**
     * The size in bytes to make buffers for connections
     *
     * @return the size in bytes to make buffers for connections
     */
    @NonNull
    Optional<Integer> bufferSize();

    /**
     * The tls algorithm. Default is {@value "SunX509"} when not set
     *
     * @return the tls algorithm
     */
    @NonNull
    Optional<String> tlsAlgorithm();

    /**
     * The ssl context.
     *
     * @return the ssl context
     */
    @NonNull
    Optional<SSLContext> sslContext();

    /**
     * Whether the client verifies that the server certificate is issued for the host it connects to.
     * Only applies when {@link #sslContext()} is present.
     *
     * @return {@code true} if the server hostname is verified
     */
    boolean tlsVerifyHostname();

    /**
     * The path to the credentials file for creating an AuthHandler
     *
     * @return the path to the credentials file for creating an AuthHandler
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

    /**
     * The maximum time closing the client waits for in-flight work to finish and for the connection to drain before
     * it is closed. Defaults to {@link #DEFAULT_DRAIN_TIMEOUT}.
     *
     * @return the drain timeout
     */
    default @NonNull Duration drainTimeout() {
        return DEFAULT_DRAIN_TIMEOUT;
    }

}
