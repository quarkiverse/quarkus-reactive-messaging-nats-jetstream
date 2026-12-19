package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ConnectionConfigurationMapper;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.vertx.mutiny.core.Vertx;

/**
 * Creates further {@link Client}s against the default datasource's server (Dev Services), for tests that close or
 * break a client without affecting the application's own. Add it to the test archive and inject it.
 */
@ApplicationScoped
public class SecondClients {

    @Inject
    Vertx vertx;

    @Inject
    TracerFactory tracerFactory;

    @Inject
    Serializer serializer;

    @Inject
    ClientConfiguration clientConfiguration;

    @Inject
    ConnectionConfigurationMapper connectionConfigurationMapper;

    public Client create() {
        final var configuration = connectionConfigurationMapper.map(clientConfiguration.connection());
        return new VertxClientFactory(vertx, tracerFactory).create(configuration, clientConfiguration.threadPool(),
                serializer);
    }
}
