package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.HeartbeatAlarmException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.SubscriptionException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * A push subscription runs its dispatcher on the connection executor (the Quarkus worker pool), so cancelling it must
 * release the dispatcher; otherwise every cancelled subscription keeps a worker thread, and once the pool is
 * exhausted new subscriptions silently receive nothing. Missed idle heartbeats fail only a subscription that opts in.
 */
public class PushSubscriptionTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_THREADS = 10;

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Data.class, ClientConsumerConfiguration.class, PushConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties")
            .overrideConfigKey("quarkus.thread-pool.max-threads", String.valueOf(MAX_THREADS))
            .overrideConfigKey(
                    "quarkus.log.category.\"io.quarkiverse.reactive.messaging.nats.jetstream.client.ConsumerImpl\".level",
                    "DEBUG");

    @Inject
    Client client;

    @Test
    void cancelledSubscriptionsReleaseTheirDispatcher() throws InterruptedException {
        for (int i = 0; i < 3 * MAX_THREADS; i++) {
            final var consumer = "push-subscription-" + UUID.randomUUID();
            client.consumerManagement("client-test")
                    .addIfAbsent(new PushConsumerConfiguration(consumer, "client-test.push", "_push." + consumer))
                    .await().atMost(TIMEOUT);
            final var received = new CountDownLatch(1);
            final var failure = new AtomicReference<Throwable>();
            final var subscription = client.<String> subscribe("client-test", consumer)
                    .subscribe().with(message -> {
                        received.countDown();
                        message.ack();
                    }, failure::set);
            client.publish(Message.of("message-" + i), "client-test", "client-test.push").await().atMost(TIMEOUT);

            if (!received.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                // Diagnostics for intermittent failures on CI: whether the server delivered the message to the client
                final var info = client.consumerManagement("client-test").consumer(consumer).await().atMost(TIMEOUT);
                fail("Message %d not received by consumer %s: subscription failure=%s, delivered=%s, pending=%d, "
                        + "acknowledge pending=%d, push bound=%s, running dispatchers=%d (max threads %d)", i, consumer,
                        failure.get(), info.delivered(), info.pending(), info.acknowledgePending(), info.pushBound(),
                        runningDispatchers(), MAX_THREADS);
            }
            subscription.cancel();
            client.consumerManagement("client-test").delete(consumer).await().atMost(TIMEOUT);
        }
    }

    @Test
    void pushSubscriptionsAreBoundOnTheClientThreadPoolWithoutAThreadOfTheirOwn() throws InterruptedException {
        final var before = consumerWorkerThreads();
        final var subscriptions = new java.util.ArrayList<io.smallrye.mutiny.subscription.Cancellable>();
        try {
            for (int i = 0; i < 3; i++) {
                final var consumer = "push-thread-" + UUID.randomUUID();
                client.consumerManagement("client-test")
                        .addIfAbsent(new PushConsumerConfiguration(consumer, "client-test.push", "_push." + consumer))
                        .await().atMost(TIMEOUT);
                final var received = new CountDownLatch(1);
                subscriptions.add(client.<String> subscribe("client-test", consumer).subscribe().with(message -> {
                    received.countDown();
                    message.ack();
                }));
                client.publish(Message.of("thread-" + i), "client-test", "client-test.push").await().atMost(TIMEOUT);
                assertThat(received.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            }

            assertThat(consumerWorkerThreads()).isEqualTo(before);
        } finally {
            subscriptions.forEach(io.smallrye.mutiny.subscription.Cancellable::cancel);
        }
    }

    @Test
    void missedHeartbeatsDoNotFailAPushSubscription() throws InterruptedException {
        final var failure = subscribeAndRemoveConsumer(false);

        // The heartbeats are missed after three idle heartbeat intervals
        Thread.sleep(3000);
        assertThat(failure.get()).isNull();
    }

    @Test
    void missedHeartbeatsFailASubscriptionThatOptsIn() {
        final var failure = subscribeAndRemoveConsumer(true);

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(failure.get())
                .isInstanceOf(SubscriptionException.class)
                .hasCauseInstanceOf(HeartbeatAlarmException.class));
    }

    /**
     * Subscribes to a push consumer with an idle heartbeat and removes the consumer, so that its heartbeats stop.
     *
     * @return the failure of the subscription, if any
     */
    private AtomicReference<Throwable> subscribeAndRemoveConsumer(boolean failOnMissedHeartbeats) {
        final var consumer = "push-heartbeat-" + UUID.randomUUID();
        client.consumerManagement("client-test")
                .addIfAbsent(new PushConsumerConfiguration(consumer, "client-test.push", "_push." + consumer,
                        Optional.of(Duration.ofMillis(500))))
                .await().atMost(TIMEOUT);
        final var failure = new AtomicReference<Throwable>();
        final var received = new CountDownLatch(1);
        final var messages = failOnMissedHeartbeats
                ? client.<String> subscribeFailingOnMissedHeartbeats("client-test", consumer,
                        (message, ignored) -> message.term())
                : client.<String> subscribe("client-test", consumer);
        messages.subscribe().with(message -> {
            received.countDown();
            message.ack();
        }, failure::set);
        client.publish(Message.of("heartbeat"), "client-test", "client-test.push").await().atMost(TIMEOUT);
        await().atMost(TIMEOUT).until(() -> received.getCount() == 0);

        client.consumerManagement("client-test").delete(consumer).await().atMost(TIMEOUT);
        return failure;
    }

    private static long consumerWorkerThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("consumer-worker-"))
                .count();
    }

    private static long runningDispatchers() {
        return Thread.getAllStackTraces().values().stream()
                .filter(stack -> Arrays.stream(stack)
                        .anyMatch(frame -> frame.getClassName().equals("io.nats.client.impl.NatsDispatcher")
                                && frame.getMethodName().equals("run")))
                .count();
    }
}
