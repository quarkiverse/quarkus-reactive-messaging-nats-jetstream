package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;

import org.jspecify.annotations.NonNull;

import io.nats.client.Nats;
import io.nats.client.Options;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ThreadPoolConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ConnectionConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ConnectionExecutor;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ConnectionListener;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ErrorListener;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.HeartbeatAlarms;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer;

abstract class AbstractClientFactory implements ClientFactory {

    @Override
    public @NonNull Client create(@NonNull final ConnectionConfiguration configuration,
            @NonNull final ThreadPoolConfiguration threadPoolConfiguration,
            @NonNull Serializer serializer) throws ClientException {
        ClientThreadPool threadPool = null;
        ConnectionExecutor connectionExecutor = null;
        NativeConnection connection = null;
        try {
            threadPool = ClientThreadPool.of(threadPoolConfiguration);
            connectionExecutor = ConnectionExecutor.of();
            final var heartbeatAlarms = new HeartbeatAlarms();
            connection = NativeConnection
                    .of(Nats.connect(createConnectionOptions(configuration, connectionExecutor, heartbeatAlarms)));
            return create(connection, threadPool, serializer, connectionExecutor, heartbeatAlarms,
                    configuration.drainTimeout());
        } catch (Exception e) {
            if (connection != null) {
                closeConnection(connection);
            }
            if (connectionExecutor != null) {
                connectionExecutor.close();
            }
            if (threadPool != null) {
                threadPool.close();
            }
            throw new ClientException(e);
        }
    }

    abstract @NonNull Client create(@NonNull final NativeConnection connection,
            @NonNull final ClientThreadPool threadPool,
            @NonNull Serializer serializer,
            @NonNull final ConnectionExecutor connectionExecutor,
            @NonNull final HeartbeatAlarms heartbeatAlarms,
            @NonNull Duration drainTimeout);

    /**
     * Stops the reader and writer loops of a connection that failed to start up, so that the executor running them
     * can be shut down without interrupting them. The failure that caused this is already being reported, so a failure
     * to close is not reported as well.
     */
    private static void closeConnection(@NonNull NativeConnection connection) {
        try {
            connection.close();
        } catch (Exception ignoredFailure) {
        }
    }

    private Options createConnectionOptions(ConnectionConfiguration configuration,
            ConnectionExecutor connectionExecutor, HeartbeatAlarms heartbeatAlarms) throws Exception {
        final var optionsBuilder = new Options.Builder();
        optionsBuilder.servers(configuration.servers().toArray(new String[0]));
        optionsBuilder.maxReconnects(configuration.maximumReconnects());
        optionsBuilder.connectionListener(ConnectionListener.of());
        optionsBuilder.errorListener(heartbeatAlarms.listener(getErrorListener(configuration)));
        configuration.username().ifPresent(username -> optionsBuilder.userInfo(username, configuration.password().orElse("")));
        configuration.token().map(String::toCharArray).ifPresent(optionsBuilder::token);
        configuration.credentialPath().ifPresent(optionsBuilder::credentialPath);
        configuration.bufferSize().ifPresent(optionsBuilder::bufferSize);
        configuration.timeout().ifPresent(optionsBuilder::connectionTimeout);
        if (configuration.sslContext().isPresent()) {
            optionsBuilder.sslContext(configuration.sslContext().get());
            optionsBuilder.tlsVerifyHostname(configuration.tlsVerifyHostname());
        }
        configuration.tlsAlgorithm().ifPresent(optionsBuilder::tlsAlgorithm);
        optionsBuilder.executor(connectionExecutor.executorService());
        configuration.inboxPrefix().ifPresent(optionsBuilder::inboxPrefix);
        return optionsBuilder.build();
    }

    private ErrorListener getErrorListener(ConnectionConfiguration configuration) {
        return configuration.errorListener()
                .orElseGet(ErrorListener::of);
    }
}
