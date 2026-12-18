package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.eclipse.microprofile.reactive.messaging.Message;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.ReceiveFailureHandler;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ConsumerChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.FailureStrategy;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.message.Messages;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import lombok.extern.jbosslog.JBossLog;

@JBossLog
public class MessagePublisherProcessor<T> implements MessageProcessor {
    private final ConsumerChannelConfiguration channelConfiguration;
    private final Client client;
    private final AtomicReference<Health> health;
    private final AtomicInteger consecutiveFailures;
    private volatile boolean stopped;
    private volatile boolean failed;

    public MessagePublisherProcessor(@NonNull final ConsumerChannelConfiguration channelConfiguration,
            @NonNull final Client client) {
        this.channelConfiguration = channelConfiguration;
        this.client = client;
        this.health = new AtomicReference<>(Health.builder().message("Publish processor inactive").healthy(false).build());
        this.stopped = false;
        this.consecutiveFailures = new AtomicInteger();
    }

    @Override
    public @NonNull ChannelConfiguration channelConfiguration() {
        return channelConfiguration;
    }

    @Override
    public @NonNull Health health() {
        return health.get();
    }

    @Override
    public @NonNull Health readiness() {
        return Health.readiness(channelConfiguration.name(), client.connectionStatus(), health());
    }

    @Override
    public @NonNull Health liveness() {
        if (failed) {
            return health();
        }
        return Health.liveness(channelConfiguration.name(), client.connectionStatus(), stopped);
    }

    void stop() {
        this.stopped = true;
    }

    @SuppressWarnings("ReactiveStreamsUnusedPublisher")
    public Multi<Message<T>> publisher() {
        return Multi.createFrom().deferred(() -> verifyConsumer().onItem().transformToMulti(consumer -> {
            health.set(new Health(true,
                    String.format("Publish processor healthy for channel: %s", channelConfiguration.name())));
            consecutiveFailures.set(0);
            return subscribe();
        }))
                .onItem().invoke(() -> log.debugf("Received message from channel: %s", channelConfiguration.name()))
                .onFailure().invoke(failure -> {
                    log.errorf(failure, "An error occurred with message: %s", failure.getMessage());
                    if (failure instanceof ChannelFailedException) {
                        failed = true;
                        health.set(new Health(false,
                                String.format("Publish processor failed for channel: %s", channelConfiguration.name())));
                    } else {
                        health.set(new Health(false,
                                String.format("Publish processor unhealthy for channel: %s", channelConfiguration.name())));
                    }
                })
                .onFailure().retry().when(failures -> failures.onItem().transformToUniAndConcatenate(this::retry));
    }

    /**
     * Retries after a backoff that doubles with every consecutive failure, starting from {@code retry-backoff} and
     * capped by {@code retry-max-backoff}. The count of consecutive failures is reset once the subscription is
     * healthy again, so a channel resumes promptly after each transient failure however many it has had before.
     */
    private Uni<Integer> retry(Throwable failure) {
        if (stopped || failure instanceof ChannelFailedException) {
            return Uni.createFrom().failure(failure);
        }
        final var attempt = consecutiveFailures.getAndIncrement();
        final var backoff = backoff(attempt);
        log.debugf("Retrying channel: %s in %s", channelConfiguration.name(), backoff);
        return Uni.createFrom().item(attempt).onItem().delayIt().by(backoff);
    }

    private Duration backoff(int attempt) {
        final var initial = channelConfiguration.getRetryBackoff();
        final var max = channelConfiguration.getRetryMaxBackoff();
        try {
            final var backoff = initial.multipliedBy(1L << Math.min(attempt, 62));
            return backoff.compareTo(max) < 0 ? backoff : max;
        } catch (ArithmeticException e) {
            return max;
        }
    }

    /**
     * Verifies that the consumer of the channel exists on the stream, so the channel is not reported ready before
     * it is able to receive messages.
     */
    private Uni<io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.api.Consumer> verifyConsumer() {
        return client.consumerManagement(channelConfiguration.stream()).consumer(channelConfiguration.getConsumer())
                .onItem().ifNull().failWith(() -> new IllegalStateException(
                        String.format("Consumer %s not found on stream %s", channelConfiguration.getConsumer(),
                                channelConfiguration.stream())));
    }

    /**
     * Subscribes to the consumer. With the {@link FailureStrategy#FAIL} failure strategy, a message the application
     * nacks, or one that cannot be deserialized, is nacked and fails the returned stream with a
     * {@link ChannelFailedException}, which is not retried. Otherwise a message that cannot be deserialized is terminated.
     */
    private Multi<Message<T>> subscribe() {
        final var channelFailure = new CompletableFuture<Void>();
        final Consumer<Throwable> failChannel = reason -> channelFailure
                .completeExceptionally(new ChannelFailedException(channelConfiguration.name(), reason));
        final var failureStrategy = channelConfiguration.failureStrategy();
        final var messages = failureStrategy == FailureStrategy.FAIL
                ? subscribe((message, failure) -> {
                    message.nack(failure);
                    failChannel.accept(failure);
                })
                : subscribe(null);
        final Multi<Message<T>> failures = Uni.createFrom().completionStage(channelFailure)
                .onItem().transformToMulti(ignored -> Multi.createFrom().empty());
        // the failures stream ends with the messages, so that the merged stream ends with them too
        return Multi.createBy().merging().streams(
                messages.map(
                        message -> Messages.incoming(message, channelConfiguration.ackMode(), failureStrategy, failChannel))
                        .onTermination().invoke(() -> channelFailure.complete(null)),
                failures);
    }

    private Multi<io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<T>> subscribe(
            @Nullable ReceiveFailureHandler onFailure) {
        final var stream = channelConfiguration.stream();
        final var consumer = channelConfiguration.getConsumer();
        final var timeout = channelConfiguration.timeout();
        final var batchSize = channelConfiguration.batchSize();
        return channelConfiguration.<T> payloadType()
                .map(payloadType -> onFailure == null
                        ? client.subscribe(stream, consumer, timeout, batchSize, payloadType)
                        : client.subscribe(stream, consumer, timeout, batchSize, payloadType, onFailure))
                .orElseGet(() -> onFailure == null
                        ? client.<T> subscribe(stream, consumer, timeout, batchSize)
                        : client.<T> subscribe(stream, consumer, timeout, batchSize, onFailure));
    }

    /**
     * Fails an incoming channel with the {@link FailureStrategy#FAIL} failure strategy; the channel is not
     * resubscribed.
     */
    static final class ChannelFailedException extends RuntimeException {
        ChannelFailedException(String channel, Throwable reason) {
            super(String.format("Channel %s failed: %s", channel, reason.getMessage()), reason);
        }
    }
}
