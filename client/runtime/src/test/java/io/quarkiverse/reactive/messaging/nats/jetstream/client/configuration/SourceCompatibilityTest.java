package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ErrorListener;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.KeyValueConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.ObjectStoreConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;

/**
 * Code written against the 4.0.2 configuration interfaces keeps compiling: these implementations only implement the
 * methods that were abstract in 4.0.2, with their 4.0.2 types.
 */
class SourceCompatibilityTest {

    @Test
    void implementationsOf402InterfacesCompile() {
        final DataSourceConfiguration configuration = new DataSourceConfiguration402();
        final Map<String, StreamConfiguration> streams = configuration.streams();
        final List<String> servers = configuration.connection().servers();
        @SuppressWarnings("removal")
        final Optional<ErrorListener> errorListener = configuration.connection().errorListener();

        assertThat(streams).isEmpty();
        assertThat(servers).containsExactly("nats://localhost:4222");
        assertThat(errorListener).isEmpty();
        assertThat(configuration.connection().drainTimeout()).isEqualTo(Duration.ofSeconds(10));
    }

    private static final class DataSourceConfiguration402 implements DataSourceConfiguration {
        @Override
        public ConnectionConfiguration connection() {
            return new ConnectionConfiguration402();
        }

        @Override
        public ThreadPoolConfiguration threadPool() {
            return null;
        }

        @Override
        public Map<String, StreamConfiguration> streams() {
            return Map.of();
        }

        @Override
        public Map<String, Consumer> consumers() {
            return Map.of();
        }

        @Override
        public Map<String, KeyValueConfiguration> keyValues() {
            return Map.of();
        }

        @Override
        public Map<String, ObjectStoreConfiguration> objectStores() {
            return Map.of();
        }
    }

    @SuppressWarnings("removal")
    private static final class ConnectionConfiguration402 implements ConnectionConfiguration {
        @Override
        public List<String> servers() {
            return List.of("nats://localhost:4222");
        }

        @Override
        public Optional<String> username() {
            return Optional.empty();
        }

        @Override
        public Optional<String> password() {
            return Optional.empty();
        }

        @Override
        public Optional<String> token() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> timeout() {
            return Optional.empty();
        }

        @Override
        public int maximumReconnects() {
            return -1;
        }

        @Override
        public Optional<ErrorListener> errorListener() {
            return Optional.empty();
        }

        @Override
        public Optional<Integer> bufferSize() {
            return Optional.empty();
        }

        @Override
        public Optional<String> tlsAlgorithm() {
            return Optional.empty();
        }

        @Override
        public Optional<String> tlsConfigurationName() {
            return Optional.empty();
        }

        @Override
        public Optional<String> credentialPath() {
            return Optional.empty();
        }

        @Override
        public Optional<String> inboxPrefix() {
            return Optional.empty();
        }
    }
}
