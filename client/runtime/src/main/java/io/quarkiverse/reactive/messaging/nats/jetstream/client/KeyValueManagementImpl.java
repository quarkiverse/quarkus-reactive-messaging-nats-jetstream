package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.util.List;
import java.util.concurrent.ExecutorService;

import org.jspecify.annotations.NonNull;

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
        return listBucketNames()
                .onItem().transformToUni(bucketNames -> {
                    if (!bucketNames.contains(configuration.bucketName())) {
                        return add(configuration);
                    } else {
                        return Uni.createFrom().voidItem();
                    }
                })
                .onFailure().transform(KeyValueManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull Uni<List<String>> bucketNames() {
        return listBucketNames()
                .onFailure().transform(KeyValueManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    private @NonNull Uni<List<String>> listBucketNames() {
        return keyValueManagement()
                .chain(keyValueManagement -> Uni.createFrom().item(Unchecked.supplier(keyValueManagement::getBucketNames)));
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
