package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import io.nats.client.Connection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.ConsumerManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.api.Consumer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ConsumerChannelConfigurationImpl;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.helpers.test.AssertSubscriber;
import io.smallrye.mutiny.subscription.MultiEmitter;

class MessagePublisherProcessorTest {
    private final AtomicReference<Connection.Status> status = new AtomicReference<>(Connection.Status.CONNECTED);

    @Test
    void retriesSubscriptionFailuresWhileRunning() {
        final var attempts = new AtomicInteger();
        final var message = Message.of("recovered");
        final Multi<Message<String>> source = Multi.createFrom().deferred(() -> {
            if (attempts.incrementAndGet() <= 2) {
                return Multi.createFrom().failure(new IOException("Subscription timed out"));
            }
            return Multi.createFrom().item(message);
        });
        final var processor = processor(() -> source);
        final var subscriber = processor.publisher().subscribe().withSubscriber(AssertSubscriber.create(1));

        try {
            subscriber.awaitCompletion(Duration.ofSeconds(5)).assertCompleted();
            // the client message is delivered to the channel as a Reactive Messaging message
            assertThat(subscriber.getItems()).singleElement()
                    .satisfies(item -> assertThat(item.getPayload()).isEqualTo(message.getPayload()));
            assertThat(attempts.get()).isEqualTo(3);
            assertThat(processor.health().healthy()).isTrue();
        } finally {
            subscriber.cancel();
        }
    }

    @Test
    void capsRetryBackoffAtMaximum() {
        // 10ms backoff doubling per attempt would wait about 10 * (2^8 - 1) = 2550ms in total for 8 failures; capped
        // at 20ms it is about 150ms
        final var attempts = new AtomicInteger();
        final var message = Message.of("recovered");
        final Multi<Message<String>> source = Multi.createFrom().deferred(() -> {
            if (attempts.incrementAndGet() <= 8) {
                return Multi.createFrom().failure(new IOException("Subscription timed out"));
            }
            return Multi.createFrom().item(message);
        });
        final var processor = processor(() -> source);
        final var subscriber = processor.publisher().subscribe().withSubscriber(AssertSubscriber.create(1));

        try {
            subscriber.awaitCompletion(Duration.ofSeconds(1)).assertCompleted();
            assertThat(attempts.get()).isEqualTo(9);
        } finally {
            subscriber.cancel();
        }
    }

    @Test
    void restartsRetryBackoffAfterRecovery() {
        // 6 failures in a row grow the backoff to 10 * 2^6 = 640ms; after a successful resubscription the next
        // failure must be retried after the initial 10ms again
        final var attempts = new AtomicInteger();
        final var emitter = new AtomicReference<MultiEmitter<? super Message<String>>>();
        final Multi<Message<String>> source = Multi.createFrom().deferred(() -> {
            if (attempts.incrementAndGet() <= 6) {
                return Multi.createFrom().failure(new IOException("Subscription timed out"));
            }
            return Multi.createFrom().<Message<String>> emitter(emitter::set);
        });
        final var processor = processor(() -> source, () -> true, Duration.ofSeconds(60));
        final var subscriber = processor.publisher().subscribe().withSubscriber(AssertSubscriber.create(1));

        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> attempts.get() == 7 && emitter.get() != null);
            final var recovered = emitter.get();

            recovered.fail(new IOException("Disconnected"));

            await().atMost(Duration.ofMillis(300)).until(() -> attempts.get() == 8);
        } finally {
            subscriber.cancel();
        }
    }

    @Test
    void recreatesClientSubscriptionAfterFailure() {
        final var attempts = new AtomicInteger();
        final var message = Message.of("recovered");
        final var processor = processor(() -> {
            final var executor = Executors.newSingleThreadExecutor();
            final Multi<Message<String>> source = attempts.incrementAndGet() == 1
                    ? Multi.createFrom().failure(new IOException("Subscription timed out"))
                    : Multi.createFrom().item(message);
            return source.runSubscriptionOn(executor).onTermination().invoke(executor::shutdown);
        });
        final var subscriber = processor.publisher().subscribe().withSubscriber(AssertSubscriber.create(1));

        try {
            subscriber.awaitCompletion(Duration.ofSeconds(5)).assertCompleted();
            // the client message is delivered to the channel as a Reactive Messaging message
            assertThat(subscriber.getItems()).singleElement()
                    .satisfies(item -> assertThat(item.getPayload()).isEqualTo(message.getPayload()));
            assertThat(attempts.get()).isEqualTo(2);
            assertThat(processor.health().healthy()).isTrue();
        } finally {
            subscriber.cancel();
        }
    }

    @Test
    void doesNotRetrySubscriptionFailuresAfterStop() {
        final var attempts = new AtomicInteger();
        final var emitter = new AtomicReference<MultiEmitter<? super Message<String>>>();
        final Multi<Message<String>> source = Multi.createFrom().deferred(() -> {
            attempts.incrementAndGet();
            return Multi.createFrom().<Message<String>> emitter(emitter::set);
        });
        final var processor = processor(() -> source);
        final var subscriber = processor.publisher().subscribe().withSubscriber(AssertSubscriber.create(1));

        try {
            assertThat(processor.health().healthy()).isTrue();
            processor.stop();
            emitter.get().fail(new IOException("Disconnected"));

            // the channel ends instead of handing the failure of a shutdown to the application method
            subscriber.awaitCompletion(Duration.ofSeconds(5));
            assertThat(attempts.get()).isEqualTo(1);
            assertThat(processor.health().healthy()).isFalse();
        } finally {
            subscriber.cancel();
        }
    }

    @Test
    void isNotHealthyUntilConsumerExists() {
        final var consumerExists = new AtomicBoolean(false);
        final var subscriptions = new AtomicInteger();
        final var processor = processor(() -> {
            subscriptions.incrementAndGet();
            return Multi.createFrom().nothing();
        }, consumerExists::get);
        final var subscriber = processor.publisher().subscribe().withSubscriber(AssertSubscriber.create(1));

        try {
            assertThat(processor.health().healthy()).isFalse();
            assertThat(subscriptions.get()).isZero();

            consumerExists.set(true);

            await().atMost(Duration.ofSeconds(5)).until(() -> processor.health().healthy());
            assertThat(subscriptions.get()).isEqualTo(1);
        } finally {
            subscriber.cancel();
        }
    }

    @Test
    void isNotReadyButAliveWhileReconnecting() {
        final var processor = processor(() -> Multi.createFrom().nothing());
        final var subscriber = processor.publisher().subscribe().withSubscriber(AssertSubscriber.create(1));

        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> processor.readiness().healthy());

            status.set(Connection.Status.RECONNECTING);
            assertThat(processor.readiness().healthy()).isFalse();
            assertThat(processor.liveness().healthy()).isTrue();

            status.set(Connection.Status.CONNECTED);
            assertThat(processor.readiness().healthy()).isTrue();

            status.set(Connection.Status.CLOSED);
            assertThat(processor.readiness().healthy()).isFalse();
            assertThat(processor.liveness().healthy()).isFalse();

            processor.stop();
            assertThat(processor.liveness().healthy()).isTrue();
        } finally {
            subscriber.cancel();
        }
    }

    private MessagePublisherProcessor<String> processor(Supplier<Multi<Message<String>>> source) {
        return processor(source, () -> true);
    }

    private MessagePublisherProcessor<String> processor(Supplier<Multi<Message<String>>> source,
            BooleanSupplier consumerExists) {
        return processor(source, consumerExists, Duration.ofMillis(20));
    }

    @SuppressWarnings("ReactiveStreamsUnusedPublisher")
    private MessagePublisherProcessor<String> processor(Supplier<Multi<Message<String>>> source,
            BooleanSupplier consumerExists, Duration maxBackoff) {
        final var consumerManagement = (ConsumerManagement) Proxy.newProxyInstance(
                ConsumerManagement.class.getClassLoader(), new Class<?>[] { ConsumerManagement.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("consumer")) {
                        return Uni.createFrom().item(() -> consumerExists.getAsBoolean() ? consumer() : null);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final var configuration = new ConsumerChannelConfigurationImpl("test-in", "test",
                Optional.of(Duration.ofMillis(10)), Optional.of(maxBackoff), Optional.empty(),
                Optional.of("test-consumer"), Optional.empty(), 1, Duration.ofSeconds(1));
        final var client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] { Client.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("subscribe")) {
                        return source.get();
                    }
                    if (method.getName().equals("consumerManagement")) {
                        return consumerManagement;
                    }
                    if (method.getName().equals("connectionStatus")) {
                        return status.get();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return new MessagePublisherProcessor<>(configuration, client);
    }

    private Consumer consumer() {
        return (Consumer) Proxy.newProxyInstance(Consumer.class.getClassLoader(), new Class<?>[] { Consumer.class },
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
