package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration.DEFAULT_DATASOURCE;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.util.TypeLiteral;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ConnectionConfigurationMapper;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.DataSourceConfigurationProperties;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ErrorListener;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.quarkus.arc.BeanCreator;
import io.quarkus.arc.SyntheticCreationalContext;
import io.smallrye.common.annotation.Identifier;
import io.vertx.mutiny.core.Vertx;
import lombok.extern.jbosslog.JBossLog;

/**
 * Creates the JetStream {@link Client} synthetic CDI bean of a datasource. One {@link Client} bean is registered per
 * configured datasource by {@code NatsClientProcessor} in the client deployment module, which passes the datasource
 * name as the {@value #DATASOURCE_PARAM} parameter and declares every bean resolved here as an injection point. The
 * connection reports its errors to the {@link io.nats.client.ErrorListener} bean qualified with
 * {@code @Identifier(datasource)}, when there is one.
 */
@JBossLog
public class ClientBeanCreator implements BeanCreator<Client> {
    public static final String DATASOURCE_PARAM = "datasource";
    /**
     * The class names and package wildcards ({@code com.acme.*}) for which the payload type header of received messages
     * is honoured, on top of the JDK value and collection types: the application's classes and packages and
     * {@code quarkus.messaging.nats.allowed-payload-types}.
     */
    public static final String ALLOWED_PAYLOAD_TYPES_PARAM = "allowed-payload-types";
    private static final TypeLiteral<Instance<io.nats.client.ErrorListener>> ERROR_LISTENERS = new TypeLiteral<>() {
    };

    @Override
    public Client create(SyntheticCreationalContext<Client> context) {
        final var datasource = (String) context.getParams().get(DATASOURCE_PARAM);
        final var configuration = dataSourceConfiguration(context.getInjectedReference(ClientConfiguration.class),
                datasource);
        if (configuration.connection().servers().isEmpty()) {
            throw new IllegalStateException(Datasources.noConnectionMessage(datasource));
        }
        final var connectionConfigurationMapper = context.getInjectedReference(ConnectionConfigurationMapper.class);
        final var allowedPayloadTypes = (String[]) context.getParams().get(ALLOWED_PAYLOAD_TYPES_PARAM);
        final var clientFactory = new VertxClientFactory(context.getInjectedReference(Vertx.class),
                context.getInjectedReference(TracerFactory.class),
                allowedPayloadTypes != null ? List.of(allowedPayloadTypes) : List.of());
        warnIfErrorListenerIsConfigured(datasource, configuration);
        final var connectionConfiguration = connectionConfigurationMapper.map(configuration.connection()).toBuilder()
                .errorListener(errorListener(context, datasource))
                .build();
        return clientFactory.create(
                connectionConfiguration,
                configuration.threadPool(),
                context.getInjectedReference(Serializer.class));
    }

    /**
     * The {@link io.nats.client.ErrorListener} bean qualified with {@code @Identifier(datasource)}, adapted to the
     * client's {@link ErrorListener}; empty when there is none, so the built-in listener logging errors is used.
     */
    private @NonNull Optional<ErrorListener> errorListener(@NonNull SyntheticCreationalContext<Client> context,
            @NonNull String datasource) {
        final Instance<io.nats.client.ErrorListener> listeners = context.getInjectedReference(ERROR_LISTENERS,
                Any.Literal.INSTANCE);
        final var listener = listeners.select(Identifier.Literal.of(datasource));
        if (!listener.isResolvable()) {
            return Optional.empty();
        }
        return Optional.of(ErrorListener.of(listener.get()));
    }

    @SuppressWarnings("removal")
    private static void warnIfErrorListenerIsConfigured(@NonNull String datasource,
            @NonNull DataSourceConfigurationProperties configuration) {
        configuration.connectionProperties().configuredErrorListener().ifPresent(errorListener -> log.warnf(
                "The error-listener setting of datasource %s (%s) is deprecated and has no effect. Provide an "
                        + "io.nats.client.ErrorListener bean qualified with @Identifier(\"%s\") instead.",
                datasource, errorListener, datasource));
    }

    private @NonNull DataSourceConfigurationProperties dataSourceConfiguration(@NonNull ClientConfiguration configuration,
            @NonNull String datasource) {
        if (DEFAULT_DATASOURCE.equals(datasource)) {
            return configuration;
        }
        return Optional.ofNullable(configuration.dataSourceProperties().get(datasource))
                .orElseThrow(() -> new IllegalArgumentException(
                        "Connection configuration not configured for datasource: " + datasource));
    }
}
