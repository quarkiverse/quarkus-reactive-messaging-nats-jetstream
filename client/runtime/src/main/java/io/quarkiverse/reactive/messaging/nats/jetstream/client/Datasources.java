package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration.DEFAULT_DATASOURCE;

import java.util.Optional;

import jakarta.enterprise.inject.Instance;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.DataSourceConfiguration;
import io.smallrye.common.annotation.Identifier;

/**
 * Resolves the {@link Client} bean and configuration of a datasource by name.
 * <p>
 * One {@link Client} bean is registered per datasource found in the configuration at build time (ADR 0001), so a
 * datasource that only appears in runtime configuration has no bean. Looking one up fails with a message naming the
 * datasource and explaining build-time discovery.
 */
public final class Datasources {

    private Datasources() {
    }

    /**
     * The {@link Client} of the given datasource.
     *
     * @throws IllegalStateException if no {@link Client} bean is registered for the datasource
     */
    public static @NonNull Client client(@NonNull Instance<Client> clients, @NonNull String datasource) {
        final var instance = clients.select(Identifier.Literal.of(datasource));
        if (instance.isUnsatisfied()) {
            throw new IllegalStateException(unknownDatasourceMessage(datasource));
        }
        return instance.get();
    }

    /**
     * The configuration of the given datasource, or empty if it is not configured.
     */
    public static @NonNull Optional<DataSourceConfiguration> configuration(@NonNull ClientConfiguration configuration,
            @NonNull String datasource) {
        if (DEFAULT_DATASOURCE.equals(datasource)) {
            return Optional.of(configuration);
        }
        return Optional.ofNullable(configuration.namedDatasource().get(datasource));
    }

    /**
     * Whether the datasource has a connection, i.e. at least one server is configured. Only the default datasource
     * can be left without one, by applications that only use named datasources.
     */
    public static boolean hasConnection(@NonNull DataSourceConfiguration configuration) {
        return !configuration.connection().servers().isEmpty();
    }

    /**
     * Whether the datasource declares any JetStream resource (stream, consumer, key-value store or object store).
     */
    public static boolean hasResources(@NonNull DataSourceConfiguration configuration) {
        return !configuration.streams().isEmpty() || !configuration.consumers().isEmpty()
                || !configuration.keyValues().isEmpty() || !configuration.objectStores().isEmpty();
    }

    /**
     * The message of the failure reported when the client of a datasource without a connection is used.
     */
    public static @NonNull String noConnectionMessage(@NonNull String datasource) {
        final var property = DEFAULT_DATASOURCE.equals(datasource)
                ? "quarkus.messaging.nats.connection.servers"
                : String.format("quarkus.messaging.nats.data-sources.%s.connection.servers", datasource);
        return String.format("No connection configured for datasource: %s. Set %s", datasource, property);
    }

    /**
     * The message of the failure reported for a datasource that has no {@link Client} bean.
     */
    public static @NonNull String unknownDatasourceMessage(@NonNull String datasource) {
        return String.format(
                "Unknown datasource: %s. Datasources are discovered at build time from the quarkus.messaging.nats.data-sources.%s.* "
                        + "properties, so a datasource configured only at runtime (for example through environment variables or "
                        + "a config map) has no client. Add its configuration to application.properties before building the application",
                datasource, datasource);
    }
}
