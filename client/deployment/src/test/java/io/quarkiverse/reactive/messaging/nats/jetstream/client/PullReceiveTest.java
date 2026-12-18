package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.nats.client.Dispatcher;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ConnectionConfigurationMapper;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.core.Vertx;

/**
 * {@code next}, {@code fetch} and push {@code subscribe} tell "no message" apart from "broken", never lose a message
 * they have taken and stop taking messages when cancelled.
 */
public class PullReceiveTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String STREAM = "client-test";

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(
                    () -> ShrinkWrap.create(JavaArchive.class).addClasses(Data.class, ClientConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties");

    @Inject
    Client client;

    @Inject
    Vertx vertx;

    @Inject
    TracerFactory tracerFactory;

    @Inject
    Serializer serializer;

    @Inject
    ClientConfiguration clientConfiguration;

    @Inject
    ConnectionConfigurationMapper connectionConfigurationMapper;

    @Test
    void nextFailsWhenTheConnectionClosesWhileWaiting() throws Exception {
        final var subject = subject();
        final var consumer = consumer(subject);
        final var closingClient = createClient();
        try {
            final var result = closingClient.<Data> next(STREAM, consumer, Duration.ofSeconds(5))
                    .subscribeAsCompletionStage();
            Thread.sleep(500);

            closingClient.nativeConnection().close();

            assertThatThrownBy(() -> result.get(TIMEOUT.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class);
        } finally {
            closingClient.close();
        }
    }

    @Test
    void nextReturnsNullWhenThereIsNoMessage() {
        final var consumer = consumer(subject());

        final var message = client.<Data> next(STREAM, consumer, Duration.ofSeconds(1)).await().atMost(TIMEOUT);

        assertThat(message).isNull();
    }

    @Test
    void nextLooksTheConsumerUpOnlyBeforeTakingTheMessage() throws Exception {
        final var subject = subject();
        final var consumer = consumer(subject);
        publish(new Data("1"), subject);
        final var lookups = consumerInfoRequests(consumer);
        try {
            final var message = client.next(STREAM, consumer, TIMEOUT, Data.class).await().atMost(TIMEOUT);

            assertThat(message.getPayload()).isEqualTo(new Data("1"));
            ack(message);
            Thread.sleep(200);
            assertThat(lookups.count()).isEqualTo(1);
        } finally {
            lookups.close();
        }
    }

    @Test
    void pullSubscriptionDoesNotLookTheConsumerUpPerBatch() throws Exception {
        final var subject = subject();
        final var consumer = consumer(subject);
        final var lookups = consumerInfoRequests(consumer);
        final var received = new CopyOnWriteArrayList<Data>();
        final var subscription = client.subscribe(STREAM, consumer, Duration.ofMillis(200), 10, Data.class)
                .subscribe().with(message -> {
                    received.add(message.getPayload());
                    message.ack();
                });
        try {
            publish(new Data("1"), subject);
            Awaitility.await().atMost(TIMEOUT).until(() -> received.size() == 1);
            final var afterBinding = lookups.count();
            // several pull windows go by
            Thread.sleep(1500);
            publish(new Data("2"), subject);
            Awaitility.await().atMost(TIMEOUT).until(() -> received.size() == 2);

            assertThat(lookups.count()).isEqualTo(afterBinding);
        } finally {
            subscription.cancel();
            lookups.close();
        }
    }

    @Test
    void cancelledFetchTakesNoFurtherMessages() throws Exception {
        final var subject = subject();
        final var consumer = consumer(subject);
        publish(new Data("1"), subject);
        final var received = new CopyOnWriteArrayList<Message<Data>>();
        final var subscription = new AtomicReference<io.smallrye.mutiny.subscription.Cancellable>();
        subscription.set(client.fetch(STREAM, consumer, Duration.ofSeconds(5), 10, Data.class)
                .subscribe().with(received::add));
        Awaitility.await().atMost(TIMEOUT).until(() -> received.size() == 1);

        subscription.get().cancel();
        Thread.sleep(200);
        publish(new Data("2"), subject);

        final var next = client.next(STREAM, consumer, Duration.ofSeconds(2), Data.class).await().atMost(TIMEOUT);
        assertThat(next).isNotNull();
        assertThat(next.getPayload()).isEqualTo(new Data("2"));
        ack(next);
        ack(received.getFirst());
        assertThat(received).hasSize(1);
    }

    @Test
    void cancelledFetchNaksTheMessagesItTookButDidNotDeliver() throws Exception {
        final var subject = subject();
        final var consumer = consumer(subject);
        for (int i = 1; i <= 5; i++) {
            publish(new Data(String.valueOf(i)), subject);
        }

        // Takes the first message and cancels the fetch, which pulled a batch of up to 10 messages
        final var first = client.fetch(STREAM, consumer, Duration.ofSeconds(5), 10, Data.class)
                .select().first().collect().first().await().atMost(TIMEOUT);
        assertThat(first.getPayload()).isEqualTo(new Data("1"));
        ack(first);
        // The others are redelivered right away, not after the ack wait nor once the pull of the fetch expires
        final var redelivered = new CopyOnWriteArrayList<Data>();
        Awaitility.await().atMost(Duration.ofSeconds(3)).until(() -> {
            client.fetch(STREAM, consumer, Duration.ofMillis(300), 10, Data.class)
                    .onItem().call(message -> Uni.createFrom().completionStage(message.ack()))
                    .subscribe().asStream()
                    .forEach(message -> redelivered.add(message.getPayload()));
            return redelivered.size() >= 4;
        });
        assertThat(redelivered).containsExactlyInAnyOrder(new Data("2"), new Data("3"), new Data("4"), new Data("5"));
    }

    @Test
    void pushSubscribeToAMissingConsumerFailsWithConsumerNotFound() {
        final var missing = "missing-" + UUID.randomUUID();

        assertThatThrownBy(() -> client.<Data> subscribe(STREAM, missing).toUni().await().atMost(TIMEOUT))
                .rootCause()
                .isNotInstanceOf(NullPointerException.class)
                .hasMessageContaining("not found")
                .hasMessageContaining(missing);
    }

    private String subject() {
        return "client-test.pull-receive." + UUID.randomUUID();
    }

    private String consumer(String subject) {
        final var consumer = "pull-receive-" + UUID.randomUUID();
        client.consumerManagement(STREAM).addIfAbsent(new ClientConsumerConfiguration(consumer, Set.of(subject)))
                .await().atMost(TIMEOUT);
        return consumer;
    }

    private void publish(Data data, String subject) {
        client.publish(Message.of(data), STREAM, subject).await().atMost(TIMEOUT);
    }

    private void ack(Message<?> message) {
        Uni.createFrom().completionStage(message.ack()).await().atMost(TIMEOUT);
    }

    private Client createClient() {
        final var configuration = connectionConfigurationMapper.map(clientConfiguration.connection());
        return new VertxClientFactory(vertx, tracerFactory).create(configuration, clientConfiguration.threadPool(),
                serializer);
    }

    /**
     * Counts the consumer info requests for the consumer made through the JetStream API, as seen by a plain NATS
     * subscriber of the API subject.
     */
    @SuppressWarnings("resource")
    private ApiRequests consumerInfoRequests(String consumer) throws Exception {
        final var count = new AtomicInteger();
        final var connection = client.nativeConnection();
        final var dispatcher = connection.createDispatcher(message -> count.incrementAndGet());
        dispatcher.subscribe("$JS.API.CONSUMER.INFO." + STREAM + "." + consumer);
        connection.flush(TIMEOUT);
        return new ApiRequests(count, dispatcher, client);
    }

    private record ApiRequests(AtomicInteger counter, Dispatcher dispatcher, Client client) {
        int count() {
            return counter.get();
        }

        @SuppressWarnings("resource")
        void close() {
            client.nativeConnection().closeDispatcher(dispatcher);
        }
    }
}
