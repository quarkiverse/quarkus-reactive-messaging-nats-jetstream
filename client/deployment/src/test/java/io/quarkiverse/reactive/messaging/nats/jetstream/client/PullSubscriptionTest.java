package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import io.smallrye.mutiny.subscription.Cancellable;

/**
 * Every fetch and pull subscription binds a subscription on the connection, which must be unsubscribed once the
 * stream terminates; otherwise each fetch, retry or cancelled subscription leaves one behind for good.
 */
public class PullSubscriptionTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration PULL_TIMEOUT = Duration.ofMillis(500);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(
                    () -> ShrinkWrap.create(JavaArchive.class).addClasses(Data.class, ClientConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties");

    @Inject
    Client client;

    @Test
    void fetchUnsubscribesItsSubscription() throws Exception {
        final var subject = addConsumer("fetch-subscription");
        final var baseline = subscriptions();

        for (int i = 0; i < 5; i++) {
            client.publish(Message.of(new Data("fetch-" + i)), "client-test", subject).await().atMost(TIMEOUT);
            final var fetched = client.<Data> fetch("client-test", "fetch-subscription", PULL_TIMEOUT, 10, Data.class)
                    .onItem().call(message -> Uni.createFrom().completionStage(message.ack()))
                    .collect().asList().await().atMost(TIMEOUT);
            assertThat(fetched).extracting(Message::getPayload).containsExactly(new Data("fetch-" + i));
        }

        Awaitility.await().atMost(TIMEOUT).until(() -> subscriptions() == baseline);
    }

    @Test
    void cancelledSubscriptionUnsubscribes() throws Exception {
        final var subject = addConsumer("cancelled-subscription");
        final var baseline = subscriptions();

        for (int i = 0; i < 3; i++) {
            final var received = new CopyOnWriteArrayList<Data>();
            final var subscription = subscribe(
                    client.subscribe("client-test", "cancelled-subscription", PULL_TIMEOUT, 10, Data.class), received,
                    new AtomicReference<>());
            try {
                final var expected = new Data("cancelled-" + i);
                client.publish(Message.of(expected), "client-test", subject).await().atMost(TIMEOUT);
                Awaitility.await().atMost(TIMEOUT).until(() -> received.contains(expected));
            } finally {
                subscription.cancel();
            }
        }

        Awaitility.await().atMost(TIMEOUT).until(() -> subscriptions() == baseline);
    }

    /**
     * Cancelling the stream unsubscribes the subscription before the cancellation reaches the pending pull, which then
     * fails: that failure must not be reported as an error, since nobody is left to receive it.
     */
    @Test
    void cancellingPendingPullDropsNoFailure() throws Exception {
        final var subject = addConsumer("cancelled-pending-pull");
        final var baseline = subscriptions();
        final var dropped = new CopyOnWriteArrayList<Throwable>();
        Infrastructure.setDroppedExceptionHandler(dropped::add);
        try {
            for (int i = 0; i < 5; i++) {
                final var received = new CopyOnWriteArrayList<Data>();
                // a long pull timeout, so the next pull is still waiting when the stream is cancelled
                final var subscription = subscribe(
                        client.subscribe("client-test", "cancelled-pending-pull", TIMEOUT, 10, Data.class), received,
                        new AtomicReference<>());
                try {
                    final var expected = new Data("pending-" + i);
                    client.publish(Message.of(expected), "client-test", subject).await().atMost(TIMEOUT);
                    Awaitility.await().atMost(TIMEOUT).until(() -> received.contains(expected));
                } finally {
                    subscription.cancel();
                }
                Awaitility.await().atMost(TIMEOUT).until(() -> subscriptions() == baseline);
            }
            // the pending pull fails on its own worker thread right after the unsubscribe
            Thread.sleep(PULL_TIMEOUT.toMillis());
            assertThat(dropped).isEmpty();
        } finally {
            Infrastructure.resetDroppedExceptionHandler();
        }
    }

    @Test
    void sameSubscriptionCanBeSubscribedAgain() throws Exception {
        final var subject = addConsumer("resubscribed-subscription");
        final var messages = client.subscribe("client-test", "resubscribed-subscription", PULL_TIMEOUT, 10, Data.class);

        for (int i = 0; i < 2; i++) {
            final var received = new CopyOnWriteArrayList<Data>();
            final var failure = new AtomicReference<Throwable>();
            final var subscription = subscribe(messages, received, failure);
            try {
                final var expected = new Data("again-" + i);
                client.publish(Message.of(expected), "client-test", subject).await().atMost(TIMEOUT);
                Awaitility.await().atMost(TIMEOUT).until(() -> received.contains(expected) || failure.get() != null);
                assertThat(failure.get()).isNull();
            } finally {
                subscription.cancel();
            }
        }
    }

    private String addConsumer(String consumer) {
        final var subject = "client-test.pull." + consumer + "." + UUID.randomUUID();
        client.consumerManagement("client-test").addIfAbsent(new ClientConsumerConfiguration(consumer, Set.of(subject)))
                .await().atMost(TIMEOUT);
        return subject;
    }

    private static Cancellable subscribe(Multi<Message<Data>> messages, List<Data> received,
            AtomicReference<Throwable> failure) {
        return messages.subscribe().with(message -> {
            received.add(message.getPayload());
            message.ack();
        }, failure::set);
    }

    /** The number of subscriptions registered on the NATS connection of the client. */
    private int subscriptions() throws Exception {
        final var nativeConnection = client.nativeConnection();
        final var accessor = nativeConnection.getClass().getRecordComponents()[0].getAccessor();
        accessor.setAccessible(true);
        final var connection = accessor.invoke(nativeConnection);
        return ((Map<?, ?>) field(connection.getClass(), "subscribers").get(connection)).size();
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        for (var current = type; current != null; current = current.getSuperclass()) {
            try {
                final var field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException e) {
                // look in the superclass
            }
        }
        throw new NoSuchFieldException(name);
    }
}
