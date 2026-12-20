package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.util.Collections;
import java.util.Map;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;
import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.smallrye.config.WithName;

/**
 * The configuration of a datasource in {@code application.properties}. It maps the connection and the streams to
 * their configuration types, so that {@link DataSourceConfiguration#connection()} and
 * {@link DataSourceConfiguration#streams()} keep the types that other implementations of
 * {@link DataSourceConfiguration} implement.
 */
public interface DataSourceConfigurationProperties extends DataSourceConfiguration {

    /**
     * Retrieves the connection configuration for the datasource.
     * This configuration contains details such as server URIs, authentication
     * credentials, SSL settings, connection timeouts, and other parameters required
     * to establish and manage a connection to the NATS server.
     *
     * @return the {@link ConnectionConfigurationProperties} for the datasource
     */
    @WithName("connection")
    ConnectionConfigurationProperties connectionProperties();

    /**
     * The stream configurations. The name of a stream defaults to its map key.
     *
     * @return the configured streams by configuration key
     */
    @WithName("streams")
    @ConfigDocMapKey("streams")
    Map<String, StreamConfigurationProperties> streamProperties();

    @Override
    default ConnectionConfiguration connection() {
        return connectionProperties();
    }

    @Override
    default Map<String, StreamConfiguration> streams() {
        return Collections.unmodifiableMap(streamProperties());
    }
}
