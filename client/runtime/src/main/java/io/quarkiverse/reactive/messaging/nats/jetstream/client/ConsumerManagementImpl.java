package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.ZonedDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;

import org.jspecify.annotations.NonNull;

import io.nats.client.api.ConsumerInfo;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.ConsumerManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.ConsumerManagementException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.api.Consumer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.configuration.ConsumerConfiguration;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.unchecked.Unchecked;
import lombok.RequiredArgsConstructor;

@SuppressWarnings("ReactiveStreamsUnusedPublisher")
@RequiredArgsConstructor
class ConsumerManagementImpl implements ConsumerManagement {
    private final String stream;
    private final NativeConnection connection;
    private final Context context;

    @Override
    public @NonNull Uni<Consumer> addIfAbsent(@NonNull final ConsumerConfiguration configuration) {
        return consumerInfo(configuration.name())
                .onItem().ifNotNull().invoke(existing -> warnIfDifferent(configuration, existing.getConsumerConfiguration()))
                .onItem().ifNotNull().transform(Consumer::of)
                .onItem().ifNull().switchTo(() -> createConsumer(configuration))
                .onFailure().transform(ConsumerManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull Uni<Void> delete(@NonNull final String consumer) {
        return jetStreamManagement()
                .chain(jetStreamManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(() -> jetStreamManagement.deleteConsumer(stream, consumer))))
                .chain(deleted -> deleted ? Uni.createFrom().voidItem()
                        : Uni.createFrom()
                                .failure(() -> new RuntimeException(
                                        String.format("Consumer %s in stream %s not deleted", consumer, stream))))
                .onFailure().transform(ConsumerManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull Uni<Void> pause(@NonNull final String consumer,
            @NonNull final ZonedDateTime pauseUntil) {
        return jetStreamManagement().chain(jetStreamManagement -> Uni.createFrom().item(
                Unchecked.supplier(() -> jetStreamManagement.pauseConsumer(stream, consumer, pauseUntil))))
                .chain(response -> response.isPaused() ? Uni.createFrom().voidItem()
                        : Uni.createFrom()
                                .failure(() -> new RuntimeException(
                                        String.format("Consumer %s in stream %s not paused", consumer, stream))))
                .onFailure().transform(ConsumerManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull Uni<Void> resume(@NonNull final String consumer) {
        return jetStreamManagement()
                .chain(jetStreamManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(() -> jetStreamManagement.resumeConsumer(stream, consumer))))
                .chain(response -> response ? Uni.createFrom().voidItem()
                        : Uni.createFrom()
                                .failure(() -> new RuntimeException(
                                        String.format("Consumer %s in stream %s not resumed", consumer, stream))))
                .onFailure().transform(ConsumerManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull Uni<Consumer> consumer(@NonNull final String consumer) {
        return consumerInfo(consumer)
                .onItem().ifNotNull().transform(Consumer::of)
                .onFailure().transform(ConsumerManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    public @NonNull Multi<Consumer> consumers() {
        return jetStreamManagement()
                .chain(jetStreamManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(() -> jetStreamManagement.getConsumerNames(stream))))
                .onItem().transformToMulti(consumers -> Multi.createFrom().items(consumers.stream()))
                .onItem().transformToUniAndMerge(this::consumerInfo)
                .select().where(Objects::nonNull)
                .onItem().transform(Consumer::of)
                .onFailure().transform(ConsumerManagementException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @SuppressWarnings("resource")
    private @NonNull Uni<NativeJetStreamManagement> jetStreamManagement() {
        return Uni.createFrom().item(Unchecked.supplier(connection()::jetStreamManagement))
                .map(NativeJetStreamManagement::of);
    }

    private @NonNull Uni<Consumer> createConsumer(@NonNull final ConsumerConfiguration configuration) {
        return jetStreamManagement()
                .chain(jetStreamManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(
                                () -> jetStreamManagement.createConsumer(stream, ConsumerConfiguration.of(configuration)))))
                .map(Consumer::of);
    }

    /**
     * Looks the consumer up by name, without leaving the calling thread, emitting null when it does not exist.
     */
    @NonNull
    Uni<ConsumerInfo> consumerInfo(@NonNull final String consumer) {
        return jetStreamManagement()
                .chain(jetStreamManagement -> Uni.createFrom()
                        .item(Unchecked.supplier(() -> jetStreamManagement.getConsumerInfo(stream, consumer))))
                .onFailure(ConfigurationDrift::isConsumerNotFound).recoverWithNull();
    }

    private void warnIfDifferent(@NonNull final ConsumerConfiguration configuration,
            final io.nats.client.api.@NonNull ConsumerConfiguration actual) {
        final var expected = ConsumerConfiguration.of(configuration);
        ConfigurationDrift.of(String.format("Consumer %s of stream %s", configuration.name(), stream))
                .compare("filter-subjects", expected.getFilterSubjects(), actual.getFilterSubjects())
                .compare("deliver-policy", expected.getDeliverPolicy(), actual.getDeliverPolicy())
                .compare("replay-policy", expected.getReplayPolicy(), actual.getReplayPolicy())
                .compare("description", configuration.description(), actual.getDescription())
                .compare("acknowledge-wait", configuration.acknowledgeWait(), actual.getAckWait())
                .compare("max-deliver", configuration.maxDeliver(), actual.getMaxDeliver())
                .compare("max-acknowledge-pending", configuration.maxAcknowledgePending(), actual.getMaxAckPending())
                .compare("inactive-threshold", configuration.inactiveThreshold(), actual.getInactiveThreshold())
                .compare("backoff", configuration.backoff(), actual.getBackoff())
                .compare("deliver-subject", Optional.ofNullable(expected.getDeliverSubject()), actual.getDeliverSubject())
                .compare("deliver-group", Optional.ofNullable(expected.getDeliverGroup()), actual.getDeliverGroup())
                .warnIfDifferent();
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
