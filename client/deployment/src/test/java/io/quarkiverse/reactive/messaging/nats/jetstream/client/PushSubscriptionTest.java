package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.subscription.Cancellable;

/**
 * A push subscription runs its dispatcher on a thread of the connection executor, which creates a thread per task, so
 * cancelling it must release the dispatcher; otherwise every cancelled subscription keeps a thread for good.
 */
public class PushSubscriptionTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int SUBSCRIPTIONS = 30;
    private static final String CONSUMER_LOGGER = "io.quarkiverse.reactive.messaging.nats.jetstream.client.ConsumerImpl";

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Data.class, ClientConsumerConfiguration.class, PushConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties")
            .overrideConfigKey("quarkus.log.category.\"" + CONSUMER_LOGGER + "\".level", "DEBUG");

    @Inject
    Client client;

    @Test
    void cancelledSubscriptionsReleaseTheirDispatcher() throws InterruptedException {
        final var baseline = runningDispatchers();
        for (int i = 0; i < SUBSCRIPTIONS; i++) {
            final var consumer = addConsumer();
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
                        + "acknowledge pending=%d, push bound=%s, running dispatchers=%d", i, consumer,
                        failure.get(), info.delivered(), info.pending(), info.acknowledgePending(), info.pushBound(),
                        runningDispatchers());
            }
            subscription.cancel();
            client.consumerManagement("client-test").delete(consumer).await().atMost(TIMEOUT);
        }

        Awaitility.await().atMost(TIMEOUT).until(() -> runningDispatchers() == baseline);
    }

    @Test
    void subscribingDoesNotBlockTheEventLoop() throws InterruptedException {
        final var consumer = addConsumer();
        final var subscribedOnEventLoop = new CopyOnWriteArrayList<Boolean>();
        final var handler = subscribedHandler(subscribedOnEventLoop);
        final var logger = Logger.getLogger(CONSUMER_LOGGER);
        logger.addHandler(handler);
        Cancellable subscription = null;
        try {
            final var received = new CountDownLatch(1);
            subscription = client.<String> subscribe("client-test", consumer)
                    .subscribe().with(message -> {
                        received.countDown();
                        message.ack();
                    }, failure -> {
                    });
            client.publish(Message.of("event-loop"), "client-test", "client-test.push").await().atMost(TIMEOUT);

            assertThat(received.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            // binding the push subscription looks the consumer up on the server, which blocks
            assertThat(subscribedOnEventLoop).containsExactly(false);
        } finally {
            logger.removeHandler(handler);
            if (subscription != null) {
                subscription.cancel();
            }
            client.consumerManagement("client-test").delete(consumer).await().atMost(TIMEOUT);
        }
    }

    private String addConsumer() {
        final var consumer = "push-subscription-" + UUID.randomUUID();
        client.consumerManagement("client-test")
                .addIfAbsent(new PushConsumerConfiguration(consumer, "client-test.push", "_push." + consumer))
                .await().atMost(TIMEOUT);
        return consumer;
    }

    /** Records, for each push subscription bound, whether it was bound on a Vert.x event loop thread. */
    private static Handler subscribedHandler(List<Boolean> subscribedOnEventLoop) {
        return new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getMessage() != null && record.getMessage().startsWith("Subscribed to push consumer")) {
                    subscribedOnEventLoop.add(io.vertx.core.Context.isOnEventLoopThread());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
    }

    private static long runningDispatchers() {
        return Thread.getAllStackTraces().values().stream()
                .filter(stack -> Arrays.stream(stack)
                        .anyMatch(frame -> frame.getClassName().equals("io.nats.client.impl.NatsDispatcher")
                                && frame.getMethodName().equals("run")))
                .count();
    }
}
