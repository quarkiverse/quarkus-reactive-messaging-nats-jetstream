package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.microprofile.reactive.messaging.Message;
import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.api.Consumer;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ConsumerChannelConfiguration;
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
                    health.set(new Health(false,
                            String.format("Publish processor unhealthy for channel: %s", channelConfiguration.name())));
                })
                .onFailure().retry().when(failures -> failures.onItem().transformToUniAndConcatenate(this::retry));
    }

    /**
     * Retries after a backoff that doubles with every consecutive failure, starting from {@code retry-backoff} and
     * capped by {@code retry-max-backoff}. The count of consecutive failures is reset once the subscription is
     * healthy again, so a channel resumes promptly after each transient failure however many it has had before.
     */
    private Uni<Integer> retry(Throwable failure) {
        if (stopped) {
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
    private Uni<Consumer> verifyConsumer() {
        return client.consumerManagement(channelConfiguration.stream()).consumer(channelConfiguration.getConsumer())
                .onItem().ifNull().failWith(() -> new IllegalStateException(
                        String.format("Consumer %s not found on stream %s", channelConfiguration.getConsumer(),
                                channelConfiguration.stream())));
    }

    private Multi<Message<T>> subscribe() {
        return channelConfiguration.<T> payloadType()
                .map(payloadType -> client.subscribe(channelConfiguration.stream(), channelConfiguration.getConsumer(),
                        channelConfiguration.timeout(), channelConfiguration.batchSize(), payloadType))
                .orElseGet(() -> client.<T> subscribe(channelConfiguration.stream(), channelConfiguration.getConsumer(),
                        channelConfiguration.timeout(), channelConfiguration.batchSize()))
                .map(message -> Messages.incoming(message, channelConfiguration.ackMode()));
    }
}
