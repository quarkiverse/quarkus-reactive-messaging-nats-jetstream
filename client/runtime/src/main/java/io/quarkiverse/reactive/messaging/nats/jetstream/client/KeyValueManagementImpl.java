package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.util.List;
import java.util.concurrent.ExecutorService;

import org.jspecify.annotations.NonNull;

import io.nats.client.api.KeyValueStatus;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.KeyValueManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.KeyValueManagementException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.KeyValueConfiguration;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.unchecked.Unchecked;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
class KeyValueManagementImpl implements KeyValueManagement {
    private final NativeConnection connection;
    private final Context context;

    @Override
    public @NonNull Uni<Void> addIfAbsent(@NonNull final KeyValueConfiguration configuration) {
        return status(configuration.bucketName())
                .chain(existing -> {
                    if (existing == null) {
                        return add(configuration);
                    }
                    warnIfDifferent(configuration, existing.getConfiguration());
                    return Uni.createFrom().voidItem();
                })
                .onFailure().transform(KeyValueManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull Uni<List<String>> bucketNames() {
        return keyValueManagement()
                .chain(keyValueManagement -> Uni.createFrom().item(Unchecked.supplier(keyValueManagement::getBucketNames)))
                .onFailure().transform(KeyValueManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    /**
     * Looks the bucket up by name, emitting null when it does not exist.
     */
    private @NonNull Uni<KeyValueStatus> status(@NonNull final String bucketName) {
        return keyValueManagement()
                .chain(keyValueManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(() -> keyValueManagement.getStatus(bucketName))))
                .onFailure(ConfigurationDrift::isStreamNotFound).recoverWithNull();
    }

    private static void warnIfDifferent(@NonNull final KeyValueConfiguration configuration,
            final io.nats.client.api.@NonNull KeyValueConfiguration actual) {
        final var expected = KeyValueConfiguration.of(configuration);
        ConfigurationDrift.of("Key-value store " + configuration.bucketName())
                .compare("storage-type", expected.getStorageType(), actual.getStorageType())
                .compare("replicas", configuration.replicas(), actual.getReplicas())
                .compare("max-history-per-key", (long) configuration.maxHistoryPerKey(), actual.getMaxHistoryPerKey())
                .compare("description", configuration.description(), actual.getDescription())
                .compare("max-bucket-size", configuration.maxBucketSize(), actual.getMaxBucketSize())
                .compare("ttl", configuration.ttl(), actual.getTtl())
                .compare("compression", configuration.compression(), actual.isCompressed())
                .warnIfDifferent();
    }

    private @NonNull Uni<Void> add(@NonNull final KeyValueConfiguration configuration) {
        return keyValueManagement()
                .chain(keyValueManagement -> Uni.createFrom()
                        .item(Unchecked
                                .supplier(() -> keyValueManagement.create(KeyValueConfiguration.of(configuration)))))
                .chain(keyValueStatus -> Uni.createFrom().voidItem());

    }

    private @NonNull Uni<NativeKeyValueManagement> keyValueManagement() {
        return jetStreamManagement()
                .map(Unchecked.function(NativeJetStreamManagement::keyValueManagement))
                .map(NativeKeyValueManagementDelegate::new);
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
