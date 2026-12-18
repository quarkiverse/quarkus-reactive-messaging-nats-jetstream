package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import javax.net.ssl.SSLContext;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ErrorListener;
import lombok.Builder;

@Builder(toBuilder = true)
public record ConnectionConfigurationRecord(@NonNull List<String> servers,
        @NonNull Optional<String> username,
        @NonNull Optional<String> password,
        @NonNull Optional<String> token,
        @NonNull Optional<Duration> timeout,
        int maximumReconnects,
        @NonNull Optional<ErrorListener> errorListener,
        @NonNull Optional<Integer> bufferSize,
        @NonNull Optional<String> tlsAlgorithm,
        @NonNull Optional<SSLContext> sslContext,
        boolean tlsVerifyHostname,
        @NonNull Optional<String> credentialPath,
        @NonNull Optional<String> inboxPrefix,
        @NonNull Duration drainTimeout)
        implements
            io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ConnectionConfiguration {

    public ConnectionConfigurationRecord {
        if (drainTimeout == null) {
            drainTimeout = DEFAULT_DRAIN_TIMEOUT;
        }
    }

    /**
     * The constructor of 4.0.2, before the drain timeout was added; the drain timeout is
     * {@link #DEFAULT_DRAIN_TIMEOUT}.
     */
    public ConnectionConfigurationRecord(@NonNull List<String> servers,
            @NonNull Optional<String> username,
            @NonNull Optional<String> password,
            @NonNull Optional<String> token,
            @NonNull Optional<Duration> timeout,
            int maximumReconnects,
            @NonNull Optional<ErrorListener> errorListener,
            @NonNull Optional<Integer> bufferSize,
            @NonNull Optional<String> tlsAlgorithm,
            @NonNull Optional<SSLContext> sslContext,
            boolean tlsVerifyHostname,
            @NonNull Optional<String> credentialPath,
            @NonNull Optional<String> inboxPrefix) {
        this(servers, username, password, token, timeout, maximumReconnects, errorListener, bufferSize, tlsAlgorithm,
                sslContext, tlsVerifyHostname, credentialPath, inboxPrefix, DEFAULT_DRAIN_TIMEOUT);
    }
}
