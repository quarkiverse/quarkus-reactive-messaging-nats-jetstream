package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.util.List;
import java.util.concurrent.ExecutorService;

import org.jspecify.annotations.NonNull;

import io.nats.client.api.ObjectStoreStatus;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.ObjectStoreManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.ObjectStoreManagementException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.ObjectStoreConfiguration;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.unchecked.Unchecked;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
class ObjectStoreManagementImpl implements ObjectStoreManagement {
    private final NativeConnection connection;
    private final Context context;

    @Override
    public @NonNull Uni<Void> addIfAbsent(@NonNull ObjectStoreConfiguration configuration) {
        return status(configuration.bucketName())
                .chain(existing -> {
                    if (existing == null) {
                        return add(configuration);
                    }
                    warnIfDifferent(configuration, existing.getConfiguration());
                    return Uni.createFrom().voidItem();
                })
                .onFailure().transform(ObjectStoreManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    public @NonNull Uni<List<String>> bucketNames() {
        return objectStoreManagement()
                .chain(objectStoreManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(objectStoreManagement::getBucketNames)))
                .onFailure().transform(ObjectStoreManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    /**
     * Looks the bucket up by name, emitting null when it does not exist.
     */
    private @NonNull Uni<ObjectStoreStatus> status(@NonNull final String bucketName) {
        return objectStoreManagement()
                .chain(objectStoreManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(() -> objectStoreManagement.getStatus(bucketName))))
                .onFailure(ConfigurationDrift::isStreamNotFound).recoverWithNull();
    }

    private static void warnIfDifferent(@NonNull final ObjectStoreConfiguration configuration,
            final io.nats.client.api.@NonNull ObjectStoreConfiguration actual) {
        final var expected = ObjectStoreConfiguration.of(configuration);
        ConfigurationDrift.of("Object store " + configuration.bucketName())
                .compare("storage-type", expected.getStorageType(), actual.getStorageType())
                .compare("replicas", configuration.replicas(), actual.getReplicas())
                .compare("description", configuration.description(), actual.getDescription())
                .compare("max-bucket-size", configuration.maxBucketSize(), actual.getMaxBucketSize())
                .compare("ttl", configuration.ttl(), actual.getTtl())
                .compare("compression", configuration.compression(), actual.isCompressed())
                .warnIfDifferent();
    }

    private @NonNull Uni<Void> add(@NonNull final ObjectStoreConfiguration configuration) {
        return objectStoreManagement()
                .chain(objectStoreManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(
                                () -> objectStoreManagement.create(ObjectStoreConfiguration.of(configuration)))))
                .chain(keyValueStatus -> Uni.createFrom().voidItem());
    }

    private @NonNull Uni<NativeObjectStoreManagement> objectStoreManagement() {
        return jetStreamManagement()
                .map(Unchecked.function(NativeJetStreamManagement::objectStoreManagement))
                .map(NativeObjectStoreManagementDelegate::new);
    }

    @SuppressWarnings("resource")
    private @NonNull Uni<NativeJetStreamManagement> jetStreamManagement() {
        return Uni.createFrom().item(Unchecked.supplier(connection()::jetStreamManagement))
                .map(NativeJetStreamManagement::of);
    }

    private @NonNull NativeConnection connection() {
        return connection;
    }

    private void runOnContext(@NonNull Runnable action) {
        context.runOnContext(action);
    }

    private @NonNull ExecutorService threadPool() {
        return context.threadPool();
    }
}
