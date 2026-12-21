package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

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
    private final RetryBackoff retryBackoff;
    private volatile boolean stopped;

    public MessagePublisherProcessor(@NonNull final ConsumerChannelConfiguration channelConfiguration,
            @NonNull final Client client) {
        this.channelConfiguration = channelConfiguration;
        this.client = client;
        this.health = new AtomicReference<>(Health.builder().message("Publish processor inactive").healthy(false).build());
        this.retryBackoff = new RetryBackoff(channelConfiguration.getRetryBackoff(),
                channelConfiguration.getRetryMaxBackoff());
        this.stopped = false;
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

    public void stop() {
        this.stopped = true;
    }

    @SuppressWarnings("ReactiveStreamsUnusedPublisher")
    public Multi<Message<T>> publisher() {
        return Multi.createFrom().deferred(() -> verifyConsumer().onItem().transformToMulti(consumer -> {
            // A new outage starts again from the initial backoff
            retryBackoff.reset();
            health.set(new Health(true,
                    String.format("Publish processor healthy for channel: %s", channelConfiguration.name())));
            return subscribe();
        }))
                .onItem().invoke(() -> log.debugf("Received message from channel: %s", channelConfiguration.name()))
                .onFailure().invoke(failure -> {
                    if (stopped) {
                        // on shutdown the connection is closed under the subscription, which is expected
                        log.debugf(failure, "Subscription of stopped channel %s ended: %s", channelConfiguration.name(),
                                failure.getMessage());
                    } else {
                        log.errorf(failure, "An error occurred with message: %s", failure.getMessage());
                    }
                    health.set(new Health(false,
                            String.format("Publish processor unhealthy for channel: %s", channelConfiguration.name())));
                })
                .onFailure().retry().when(failures -> failures.onItem().transformToUniAndConcatenate(
                        failure -> stopped ? Uni.createFrom().failure(failure)
                                : Uni.createFrom().item(failure).onItem().delayIt().by(retryBackoff.next())))
                // a stopped channel ends instead of handing the failure to the application method
                .onFailure(failure -> stopped).recoverWithCompletion();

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
        return channelConfiguration.payloadType()
                .map(MessagePublisherProcessor::<T> payloadClass)
                .map(payloadType -> client.subscribe(channelConfiguration.stream(), channelConfiguration.getConsumer(),
                        channelConfiguration.timeout(), channelConfiguration.batchSize(), payloadType))
                .orElseGet(() -> client.<T> subscribe(channelConfiguration.stream(), channelConfiguration.getConsumer(),
                        channelConfiguration.timeout(), channelConfiguration.batchSize()))
                .map(Messages::incoming);
    }

    /**
     * The payload type is configured per channel, so nothing checks that it matches the payload type of the channel's
     * {@code @Incoming} method: like the deserialized payload itself, it is taken on trust.
     */
    @SuppressWarnings("unchecked")
    private static <T> Class<T> payloadClass(Class<?> payloadType) {
        return (Class<T>) payloadType;
    }
}
