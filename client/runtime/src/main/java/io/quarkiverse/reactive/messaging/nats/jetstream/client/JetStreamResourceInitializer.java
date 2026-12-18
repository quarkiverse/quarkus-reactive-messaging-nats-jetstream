package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration.DEFAULT_DATASOURCE;

import java.util.Collection;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.interceptor.Interceptor;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.Consumer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.DataSourceConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.configuration.ConsumerConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.KeyValueConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.ObjectStoreConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;
import io.quarkus.runtime.StartupEvent;
import io.smallrye.common.annotation.Identifier;
import lombok.extern.jbosslog.JBossLog;

/**
 * Connects the {@link Client} of the default datasource and of every named datasource on application startup, and
 * configures the JetStream resources (streams, consumers, key-values, object stores) declared for them.
 * <p>
 * Observes {@link StartupEvent} with a priority just before {@link Interceptor.Priority#LIBRARY_BEFORE}, the priority
 * SmallRye Reactive Messaging wires its channels at when it is present, so every resource exists before a channel
 * subscribes to it.
 */
@JBossLog
@ApplicationScoped
public class JetStreamResourceInitializer {
    private final ClientConfiguration configuration;
    private final Instance<Client> clients;

    public JetStreamResourceInitializer(ClientConfiguration configuration, @Any Instance<Client> clients) {
        this.configuration = configuration;
        this.clients = clients;
    }

    void onStart(@Observes @Priority(Interceptor.Priority.LIBRARY_BEFORE - 1) StartupEvent event) {
        addJetstreamResources(DEFAULT_DATASOURCE, configuration);
        configuration.namedDatasource().forEach(this::addJetstreamResources);
    }

    private void addJetstreamResources(String datasource, DataSourceConfiguration configuration) {
        if (!connects(datasource, configuration)) {
            return;
        }
        final Client client;
        try {
            client = clients.select(Identifier.Literal.of(datasource)).get();
            // the bean is a client proxy: calling it creates, and so connects, the client now, on this thread and
            // context, rather than on its first use
            client.connectionStatus();
        } catch (Exception failure) {
            throw new RuntimeException(String.format("Failed to connect the JetStream client of datasource %s: %s",
                    datasource, failure.getMessage()), failure);
        }
        try {
            addStreamsIfAbsent(client, configuration.streams().values());
            addConsumersIfAbsent(client, configuration.consumers().values());
            addKeyValuesIfAbsent(client, configuration.keyValues().values());
            addObjectStoresIfAbsent(client, configuration.objectStores().values());
        } catch (Exception failure) {
            throw new RuntimeException(String.format("Failed to configure JetStream resources: %s", failure.getMessage()),
                    failure);
        }
    }

    /**
     * Whether the client of the datasource is connected at startup: every named datasource, and the default one unless
     * it has neither a server nor any resource configured, as in applications using named datasources only.
     */
    private static boolean connects(@NonNull String datasource, @NonNull DataSourceConfiguration configuration) {
        return !DEFAULT_DATASOURCE.equals(datasource)
                || !configuration.connection().servers().isEmpty()
                || !configuration.streams().isEmpty()
                || !configuration.consumers().isEmpty()
                || !configuration.keyValues().isEmpty()
                || !configuration.objectStores().isEmpty();
    }

    private void addConsumersIfAbsent(@NonNull Client client,
            @NonNull Collection<Consumer> consumers) {
        consumers.forEach(consumer -> addConsumerIfAbsent(client, consumer.stream(), consumer));
    }

    private void addConsumerIfAbsent(@NonNull Client client, @NonNull String stream,
            @NonNull ConsumerConfiguration configuration) {
        try {
            client.consumerManagement(stream).addIfAbsent(configuration).await().indefinitely();
        } catch (Exception e) {
            throw new RuntimeException(String.format("Failed to configure consumer %s on stream %s: %s", configuration.name(),
                    stream, e.getMessage()), e);
        }
    }

    private void addStreamsIfAbsent(@NonNull Client client, @NonNull Collection<StreamConfiguration> streams) {
        streams.forEach(configuration -> addStreamIfAbsent(client, configuration));
    }

    private void addStreamIfAbsent(@NonNull Client client, @NonNull StreamConfiguration configuration) {
        try {
            client.streamManagement().addIfAbsent(configuration).await().indefinitely();
        } catch (Exception e) {
            throw new RuntimeException(String.format("Failed to configure stream %s: %s", configuration.name(),
                    e.getMessage()), e);
        }
    }

    private void addObjectStoresIfAbsent(@NonNull Client client, @NonNull Collection<ObjectStoreConfiguration> configurations) {
        configurations.forEach(configuration -> addObjectStoreIfAbsent(client, configuration));
    }

    private void addObjectStoreIfAbsent(@NonNull Client client, @NonNull ObjectStoreConfiguration configuration) {
        try {
            client.objectStoreManagement().addIfAbsent(configuration).await().indefinitely();
        } catch (Exception e) {
            throw new RuntimeException(
                    String.format("Failed to configure object store %s: %s", configuration.bucketName(), e.getMessage()), e);
        }
    }

    private void addKeyValuesIfAbsent(@NonNull Client client, @NonNull Collection<KeyValueConfiguration> configurations) {
        configurations.forEach(configuration -> addKeyValueIfAbsent(client, configuration));
    }

    private void addKeyValueIfAbsent(@NonNull Client client, @NonNull KeyValueConfiguration configuration) {
        try {
            client.keyValueManagement().addIfAbsent(configuration).await().indefinitely();
        } catch (Exception e) {
            throw new RuntimeException(
                    String.format("Failed to configure key/value %s: %s", configuration.bucketName(), e.getMessage()), e);
        }
    }
}
