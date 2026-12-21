package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment.container.JetStreamContainer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment.container.JetStreamContainerConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.Uni;
import tools.jackson.databind.ObjectMapper;

/**
 * Receiving through the {@link Client} releases what it takes from the connection: every {@code fetch} and pull
 * subscription unsubscribes its server-side subscription when it ends, a subscription can be retried, and a closed
 * connection ends a pull subscription with a failure instead of polling forever. Runs against its own JetStream
 * Testcontainer, whose monitoring endpoint reports the subscriptions the server holds for a connection.
 */
public class SubscriptionReleaseTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration FETCH_TIMEOUT = Duration.ofMillis(500);
    private static final String STREAM = "release";
    private static final String USERNAME = "guest";
    private static final String PASSWORD = "guest";

    /**
     * The test class is loaded twice, by JUnit and by the Quarkus application, so the container is started once and
     * shared through system properties: the server URL for the application, the monitoring URL for the tests, and the
     * container itself to stop it.
     */
    private static final String CONTAINER_PROPERTY = SubscriptionReleaseTest.class.getName() + ".container";
    private static final String SERVERS_PROPERTY = SubscriptionReleaseTest.class.getName() + ".servers";
    private static final String MONITORING_PROPERTY = SubscriptionReleaseTest.class.getName() + ".monitoring";

    static {
        if (System.getProperty(SERVERS_PROPERTY) == null) {
            final var container = new JetStreamContainer(null, null, false,
                    JetStreamContainerConfiguration.of(USERNAME, PASSWORD, false, null, null));
            container.start();
            System.getProperties().put(CONTAINER_PROPERTY, container);
            System.setProperty(SERVERS_PROPERTY, "nats://" + container.getConnectionInfo());
            System.setProperty(MONITORING_PROPERTY, "http://%s:%d".formatted(container.getHost(),
                    container.getMappedPort(JetStreamContainer.NATS_HTTP_PORT)));
        }
    }

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClasses(ClientConsumerConfiguration.class,
                    SecondClients.class))
            .overrideConfigKey("quarkus.messaging.nats.devservices.enabled", "false")
            .overrideConfigKey("quarkus.messaging.nats.connection.servers", System.getProperty(SERVERS_PROPERTY))
            .overrideConfigKey("quarkus.messaging.nats.connection.username", USERNAME)
            .overrideConfigKey("quarkus.messaging.nats.connection.password", PASSWORD)
            .overrideConfigKey("quarkus.messaging.nats.streams.release.name", STREAM)
            .overrideConfigKey("quarkus.messaging.nats.streams.release.subjects", "release.>")
            .overrideConfigKey("quarkus.messaging.nats.streams.release.storage-type", "memory");

    @Inject
    SecondClients secondClients;

    @AfterAll
    static void stopNats() throws Exception {
        if (System.getProperties().remove(CONTAINER_PROPERTY) instanceof AutoCloseable container) {
            container.close();
        }
    }

    @Test
    void fetchReleasesItsSubscription() throws Exception {
        try (var client = secondClients.create()) {
            final var subject = subject();
            final var consumer = addConsumer(client, subject);
            final var before = subscriptions(client);

            for (int i = 0; i < 3; i++) {
                client.publish(Message.of("fetch-" + i), STREAM, subject).await().atMost(TIMEOUT);
                final var fetched = client.<String> fetch(STREAM, consumer, FETCH_TIMEOUT, 10, String.class)
                        .onItem().call(message -> Uni.createFrom().completionStage(message.ack()))
                        .collect().asList().await().atMost(TIMEOUT);
                assertThat(fetched).hasSize(1);
            }

            assertThat(subscriptions(client)).isEqualTo(before);
        }
    }

    @Test
    void cancelledSubscriptionReleasesItsSubscription() throws Exception {
        try (var client = secondClients.create()) {
            final var subject = subject();
            final var consumer = addConsumer(client, subject);
            final var before = subscriptions(client);
            final var received = new CopyOnWriteArrayList<String>();

            final var subscription = client.<String> subscribe(STREAM, consumer, FETCH_TIMEOUT, 10, String.class)
                    .subscribe().with(message -> {
                        received.add(message.getPayload());
                        message.ack();
                    });
            client.publish(Message.of("cancel"), STREAM, subject).await().atMost(TIMEOUT);
            Awaitility.await().atMost(TIMEOUT).until(() -> received.size() == 1);
            subscription.cancel();

            Awaitility.await().atMost(TIMEOUT).untilAsserted(() -> assertThat(subscriptions(client)).isEqualTo(before));
        }
    }

    @Test
    void retriedSubscriptionReleasesThePreviousSubscriptionAndKeepsReceiving() throws Exception {
        try (var client = secondClients.create()) {
            final var subject = subject();
            final var consumer = addConsumer(client, subject);
            final var before = subscriptions(client);
            final var received = new CopyOnWriteArrayList<String>();
            final var failure = new AtomicReference<Throwable>();
            final var subscription = client.<String> subscribe(STREAM, consumer, FETCH_TIMEOUT, 1, String.class)
                    .onItem().call(message -> Uni.createFrom().completionStage(message.ack()))
                    .onItem().invoke(message -> {
                        received.add(message.getPayload());
                        if (received.size() == 1) {
                            throw new IllegalStateException("fails the subscription to make it retry");
                        }
                    })
                    .onFailure(IllegalStateException.class).retry().atMost(5)
                    .subscribe().with(ignored -> {
                    }, failure::set);

            client.publish(Message.of("retry-0"), STREAM, subject).await().atMost(TIMEOUT);
            Awaitility.await().atMost(TIMEOUT).until(() -> received.size() == 1);
            // the pull requests of the failed attempt expire within the fetch timeout, so the next message can only be
            // delivered to the retried subscription
            Thread.sleep(2 * FETCH_TIMEOUT.toMillis());
            client.publish(Message.of("retry-1"), STREAM, subject).await().atMost(TIMEOUT);

            Awaitility.await().atMost(TIMEOUT).until(() -> received.size() == 2 || failure.get() != null);
            assertThat(failure.get()).isNull();
            assertThat(received).containsExactly("retry-0", "retry-1");
            assertThat(subscriptions(client)).isEqualTo(before + 1);

            subscription.cancel();
            Awaitility.await().atMost(TIMEOUT).untilAsserted(() -> assertThat(subscriptions(client)).isEqualTo(before));
        }
    }

    @Test
    void subscriptionCanBeSubscribedAgain() throws Exception {
        try (var client = secondClients.create()) {
            final var subject = subject();
            final var consumer = addConsumer(client, subject);
            final var subscribe = client.<String> subscribe(STREAM, consumer, FETCH_TIMEOUT, 10, String.class);

            for (int i = 0; i < 2; i++) {
                final var payload = "again-" + i;
                client.publish(Message.of(payload), STREAM, subject).await().atMost(TIMEOUT);
                final var message = subscribe.select().first().toUni().await().atMost(TIMEOUT);
                message.ack();
                assertThat(message.getPayload()).isEqualTo(payload);
            }
        }
    }

    @Test
    void closedConnectionEndsPullSubscriptionWithFailure() throws Exception {
        try (var client = secondClients.create()) {
            final var consumer = addConsumer(client, subject());
            final var failure = new AtomicReference<Throwable>();
            final var workersBefore = consumerWorkers();

            client.<String> subscribe(STREAM, consumer, FETCH_TIMEOUT, 10, String.class)
                    .subscribe().with(Message::ack, failure::set);
            Awaitility.await().atMost(TIMEOUT).until(() -> consumerWorkers().size() > workersBefore.size());

            client.nativeConnection().close();

            Awaitility.await().atMost(TIMEOUT).until(() -> failure.get() != null);
            Awaitility.await().atMost(TIMEOUT)
                    .untilAsserted(() -> assertThat(consumerWorkers()).isSubsetOf(workersBefore));
        }
    }

    @Test
    void closingTheClientStopsTheWorkersOfSubscriptionsNeverCancelled() throws Exception {
        final var workersBefore = consumerWorkers();
        final var client = secondClients.create();
        try {
            final var consumer = addConsumer(client, subject());
            client.<String> subscribe(STREAM, consumer, FETCH_TIMEOUT, 10, String.class)
                    .subscribe().with(Message::ack, failure -> {
                    });
            Awaitility.await().atMost(TIMEOUT).until(() -> consumerWorkers().size() > workersBefore.size());
            assertThat(Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> thread.getName().startsWith("consumer-worker-"))
                    .filter(thread -> !workersBefore.contains(thread.getName())))
                    .allMatch(Thread::isDaemon);
        } finally {
            client.close();
        }

        Awaitility.await().atMost(TIMEOUT).untilAsserted(() -> assertThat(consumerWorkers()).isSubsetOf(workersBefore));
    }

    private static String subject() {
        return "release." + UUID.randomUUID();
    }

    private static String addConsumer(Client client, String subject) {
        final var consumer = "release-" + UUID.randomUUID();
        client.consumerManagement(STREAM).addIfAbsent(new ClientConsumerConfiguration(consumer, Set.of(subject)))
                .await().atMost(TIMEOUT);
        return consumer;
    }

    /**
     * The number of subscriptions the server holds for the connection of the client, from its monitoring endpoint.
     */
    @SuppressWarnings("resource")
    private static int subscriptions(Client client) throws Exception {
        client.nativeConnection().flush(TIMEOUT);
        final var clientId = client.nativeConnection().getServerInfo().getClientId();
        final var uri = URI.create("%s/connz?cid=%d&subs=1".formatted(System.getProperty(MONITORING_PROPERTY), clientId));
        try (var http = HttpClient.newHttpClient()) {
            final var response = http.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
            final var connection = new ObjectMapper().readTree(response.body()).get("connections").get(0);
            return connection.get("subscriptions").asInt();
        }
    }

    private static List<String> consumerWorkers() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(Thread::isAlive)
                .map(Thread::getName)
                .filter(name -> name.startsWith("consumer-worker-"))
                .toList();
    }
}
