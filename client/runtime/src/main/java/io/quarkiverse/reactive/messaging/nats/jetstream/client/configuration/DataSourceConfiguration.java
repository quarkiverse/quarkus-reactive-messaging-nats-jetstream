package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.util.Map;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.KeyValueConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.ObjectStoreConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;
import io.quarkus.runtime.annotations.ConfigDocIgnore;

/**
 * Defines the configuration for a datasource. This interface provides access to configurations
 * related to streams, consumers, key-value buckets, and object stores within a datasource.
 * <p>
 * In configuration, a datasource is mapped by {@link DataSourceConfigurationProperties}.
 */
public interface DataSourceConfiguration {

    /**
     * Retrieves the connection configuration for the datasource.
     * This configuration contains details such as server URIs, authentication
     * credentials, SSL settings, connection timeouts, and other parameters required
     * to establish and manage a connection to the NATS server.
     *
     * @return the {@link ConnectionConfiguration} for the datasource
     */
    // In configuration, DataSourceConfigurationProperties maps the connection properties; documented there
    @ConfigDocIgnore
    ConnectionConfiguration connection();

    /**
     * The configuration of the thread pool owned by the client of the datasource. All blocking calls of the
     * client run on it: publishing, {@code next} and {@code fetch}, and managing streams, consumers, key-value stores
     * and object stores.
     */
    ThreadPoolConfiguration threadPool();

    /**
     * The stream configurations. The name of a stream defaults to its map key.
     */
    // In configuration, DataSourceConfigurationProperties maps the streams; documented there
    @ConfigDocIgnore
    Map<String, StreamConfiguration> streams();

    /**
     * Retrieves a map containing the consumer configurations for a datasource.
     * The map's keys represent the names of the consumers, and the values are
     * instances of {@link Consumer}, which provide details about each consumer's
     * configuration and associated stream.
     *
     * @return a map where the key is the default consumer name and the value is the corresponding {@link Consumer}
     */
    Map<String, Consumer> consumers();

    /**
     * The key value configurations. The bucket name of a key value defaults to its map key.
     */
    Map<String, KeyValueConfiguration> keyValues();

    /**
     * Retrieves configurations for the object stores defined within a datasource.
     * The map's keys represent the names of the object stores, and the values
     * are instances of {@link ObjectStoreConfiguration}, which define the details
     * for each object store's setup and behavior.
     *
     * @return a map where the key is the default bucket name of the object store and the value
     *         is the corresponding {@link ObjectStoreConfiguration}.
     */
    Map<String, ObjectStoreConfiguration> objectStores();
}
