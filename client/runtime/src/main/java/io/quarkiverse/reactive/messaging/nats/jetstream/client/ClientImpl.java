package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ConnectionExecutor;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.HeartbeatAlarms;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.ConsumerManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.ReceiveFailureHandler;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.KeyValue;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.KeyValueManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.ObjectStore;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.ObjectStoreManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.StreamManagement;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import lombok.extern.jbosslog.JBossLog;

@SuppressWarnings("DuplicatedCode")
@JBossLog
class ClientImpl implements Client {
    private final NativeConnection connection;
    private final Context context;
    private final ClientThreadPool threadPool;
    private final ConnectionExecutor connectionExecutor;
    private final Duration drainTimeout;
    private final Publisher publisher;
    private final ConsumerImpl consumer;
    private final StreamManagement streamManagement;
    private final KeyValueManagement keyValueManagement;
    private final ObjectStoreManagement objectStoreManagement;

    ClientImpl(@NonNull NativeConnection connection,
            @NonNull Context context,
            @NonNull ClientThreadPool threadPool,
            @NonNull ConnectionExecutor connectionExecutor,
            @NonNull HeartbeatAlarms heartbeatAlarms,
            @NonNull TracerFactory tracerFactory,
            @NonNull Serializer serializer,
            @NonNull PayloadTypes payloadTypes,
            @NonNull Duration drainTimeout) {
        this.connection = connection;
        this.context = context;
        this.threadPool = threadPool;
        this.connectionExecutor = connectionExecutor;
        this.drainTimeout = drainTimeout;
        this.publisher = new PublisherImpl(connection, context, serializer, tracerFactory);
        this.consumer = new ConsumerImpl(connection, context, serializer, payloadTypes, tracerFactory,
                heartbeatAlarms);
        this.streamManagement = new StreamManagementImpl(connection, context);
        this.keyValueManagement = new KeyValueManagementImpl(connection, context);
        this.objectStoreManagement = new ObjectStoreManagementImpl(connection, context);
    }

    @Override
    public <T> @NonNull Uni<Message<T>> publish(
            @NonNull Message<T> message, @NonNull final String stream,
            @NonNull final String subject) {
        return publisher.publish(message, stream, subject);
    }

    @Override
    public <T> @NonNull Uni<Message<T>> next(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout) {
        return this.consumer.next(stream, consumer, timeout);
    }

    @Override
    public @NonNull <T> Uni<Message<T>> next(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, @NonNull Class<T> clazz) {
        return this.consumer.next(stream, consumer, timeout, clazz);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> fetch(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout, final int batchSize) {
        return this.consumer.fetch(stream, consumer, timeout, batchSize);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> fetch(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize, @NonNull Class<T> clazz) {
        return this.consumer.fetch(stream, consumer, timeout, batchSize, clazz);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(final @NonNull String stream,
            final @NonNull String consumer,
            final @NonNull Duration timeout, final int batchSize) {
        return this.consumer.subscribe(stream, consumer, timeout, batchSize);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull Class<T> clazz) {
        return this.consumer.subscribe(stream, consumer, timeout, batchSize, clazz);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull ReceiveFailureHandler onFailure) {
        return this.consumer.subscribe(stream, consumer, timeout, batchSize, onFailure);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull Class<T> clazz, @NonNull ReceiveFailureHandler onFailure) {
        return this.consumer.subscribe(stream, consumer, timeout, batchSize, clazz, onFailure);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer) {
        return this.consumer.subscribe(stream, consumer);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribeFailingOnMissedHeartbeats(@NonNull String stream,
            @NonNull String consumer, @NonNull ReceiveFailureHandler onFailure) {
        return this.consumer.subscribeFailingOnMissedHeartbeats(stream, consumer, onFailure);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Class<T> clazz) {
        return this.consumer.subscribe(stream, consumer, clazz);
    }

    @Override
    public @NonNull StreamManagement streamManagement() {
        return streamManagement;
    }

    @Override
    public @NonNull ConsumerManagement consumerManagement(@NonNull String stream) {
        return new ConsumerManagementImpl(stream, connection, context);
    }

    @Override
    public @NonNull KeyValueManagement keyValueManagement() {
        return keyValueManagement;
    }

    @Override
    public @NonNull ObjectStoreManagement objectStoreManagement() {
        return objectStoreManagement;
    }

    @Override
    public @NonNull ObjectStore objectStore(@NonNull final String bucketName) {
        return new ObjectStoreImpl(bucketName, connection, context);
    }

    @Override
    public @NonNull KeyValue keyValue(@NonNull final String bucketName) {
        return new KeyValueImpl(bucketName, connection, context);
    }

    @Override
    public boolean closed() {
        return connection.getStatus() == io.nats.client.Connection.Status.CLOSED;
    }

    @Override
    public io.nats.client.Connection.@NonNull Status connectionStatus() {
        return connection.getStatus();
    }

    @Override
    public @NonNull NativeConnection nativeConnection() {
        return connection;
    }

    /**
     * Closes the client, bounded by the drain timeout. Work already submitted to the client's thread pool (publishes,
     * fetches, acknowledgements) is given at most half of the drain timeout to finish; the pool keeps accepting work
     * meanwhile, and during the connection drain, so that messages in flight can still be acknowledged. Then the
     * connection is drained with the rest of the drain timeout, so messages in flight are delivered, and closed. The
     * worker threads of pull subscriptions that were never cancelled stop next, then the connection executor, once
     * the reader and writer loops have delivered their last message, and the client's thread pool last.
     */
    @Override
    public void close() throws Exception {
        final var deadline = System.nanoTime() + drainTimeout.toNanos();
        try {
            if (!threadPool.awaitIdle(drainTimeout.dividedBy(2))) {
                log.warnf("In-flight work of the JetStream client did not finish within half the drain timeout of %s",
                        drainTimeout);
            }
            drainConnection(Duration.ofNanos(Math.max(deadline - System.nanoTime(), 0)));
            if (connection.getStatus() != io.nats.client.Connection.Status.CLOSED) {
                connection.close();
            }
        } finally {
            consumer.close();
            connectionExecutor.close();
            threadPool.close();
        }
    }

    private void drainConnection(@NonNull Duration timeout) {
        if (connection.getStatus() != io.nats.client.Connection.Status.CONNECTED) {
            return;
        }
        try {
            if (!connection.drain(timeout.isZero() ? Duration.ofMillis(1) : timeout)
                    .get(timeout.toMillis() + 1000, TimeUnit.MILLISECONDS)) {
                log.warnf("JetStream connection did not drain within the drain timeout of %s", drainTimeout);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warnf(e, "Failed to drain JetStream connection: %s", e.getMessage());
        }
    }
}
