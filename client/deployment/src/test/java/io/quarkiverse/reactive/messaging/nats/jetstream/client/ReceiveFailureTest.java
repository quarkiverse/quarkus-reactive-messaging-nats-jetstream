package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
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

import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.SubscriptionException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.Uni;

/**
 * A received message whose payload cannot be deserialized, or whose payload type cannot be resolved, is terminated on
 * its own: the receive stream keeps delivering the other messages and does not fail.
 */
public class ReceiveFailureTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String STREAM = "client-test";
    private static final String TYPE_HEADER = io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Headers.MESSAGE_TYPE_HEADER;

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(
                    () -> ShrinkWrap.create(JavaArchive.class).addClasses(Data.class, ClientConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties");

    @Inject
    Client client;

    @Test
    void undeserializableMessageIsTerminatedAndTheRestOfItsBatchIsDelivered() {
        final var subject = subject();
        final var consumer = consumer(subject);
        publish(Message.of(new Data("1")), subject);
        publish(Message.of("not json".getBytes(StandardCharsets.UTF_8)), subject);
        publish(Message.of(new Data("3")), subject);

        final var received = client.fetch(STREAM, consumer, TIMEOUT, 3, Data.class)
                .collect().asList().await().atMost(TIMEOUT.multipliedBy(2));

        assertThat(received).extracting(Message::getPayload).containsExactly(new Data("1"), new Data("3"));
        received.forEach(this::ack);
        assertNothingPending(consumer);
    }

    @Test
    void subscriptionKeepsDeliveringAfterAnUndeserializableMessage() {
        final var subject = subject();
        final var consumer = consumer(subject);
        publish(Message.of("not json".getBytes(StandardCharsets.UTF_8)), subject);
        publish(Message.of(new Data("2")), subject);
        publish(Message.of(new Data("3")), subject);

        final var received = new CopyOnWriteArrayList<Data>();
        final var failure = new AtomicReference<Throwable>();
        final var subscription = client.subscribe(STREAM, consumer, Duration.ofSeconds(1), 3, Data.class)
                .subscribe().with(message -> {
                    received.add(message.getPayload());
                    message.ack();
                }, failure::set);
        try {
            Awaitility.await().atMost(TIMEOUT).until(() -> received.size() == 2 || failure.get() != null);
            assertThat(failure.get()).isNull();
            assertThat(received).containsExactly(new Data("2"), new Data("3"));
            assertNothingPending(consumer);
        } finally {
            subscription.cancel();
        }
    }

    @Test
    void nextFailsOnAnUndeserializableMessageAndTerminatesIt() {
        final var subject = subject();
        final var consumer = consumer(subject);
        publish(Message.of("not json".getBytes(StandardCharsets.UTF_8)), subject);
        publish(Message.of(new Data("2")), subject);

        assertThatThrownBy(() -> client.next(STREAM, consumer, TIMEOUT, Data.class).await().atMost(TIMEOUT))
                .isInstanceOf(SubscriptionException.class);

        final var next = client.next(STREAM, consumer, TIMEOUT, Data.class).await().atMost(TIMEOUT);
        assertThat(next.getPayload()).isEqualTo(new Data("2"));
        ack(next);
        assertNothingPending(consumer);
    }

    @Test
    void nullPayloadIsReceivedAsNull() {
        final var subject = subject();
        final var consumer = consumer(subject);
        publish(Message.of(null), subject);
        publish(Message.of(null), subject);

        final var withClass = client.next(STREAM, consumer, TIMEOUT, Data.class).await().atMost(TIMEOUT);
        assertThat(withClass).isNotNull();
        assertThat(withClass.getPayload()).isNull();
        ack(withClass);

        final var withoutClass = client.<Data> next(STREAM, consumer, TIMEOUT).await().atMost(TIMEOUT);
        assertThat(withoutClass).isNotNull();
        assertThat(withoutClass.getPayload()).isNull();
        ack(withoutClass);
    }

    @Test
    void configuredPayloadTypeIgnoresTheTypeHeader() throws Exception {
        final var subject = subject();
        final var consumer = consumer(subject);
        publishRaw(subject, "java.io.File", "{\"value\":\"x\"}");

        final var received = client.next(STREAM, consumer, TIMEOUT, Data.class).await().atMost(TIMEOUT);

        assertThat(received.getPayload()).isEqualTo(new Data("x"));
        ack(received);
    }

    @Test
    void typeHeaderIsOnlyHonouredForAllowedClasses() throws Exception {
        final var subject = subject();
        final var consumer = consumer(subject);
        publishRaw(subject, "java.io.File", "\"/tmp\"");
        publishRaw(subject, "com.example.DoesNotExist", "{}");
        publish(Message.of("allowed"), subject);
        publish(Message.of(new Data("application")), subject);

        final var received = client.fetch(STREAM, consumer, TIMEOUT, 4)
                .collect().asList().await().atMost(TIMEOUT.multipliedBy(2));

        assertThat(received).extracting(Message::getPayload).containsExactly("allowed", new Data("application"));
        received.forEach(this::ack);
        assertNothingPending(consumer);
    }

    private String subject() {
        return "client-test.receive-failure." + UUID.randomUUID();
    }

    private String consumer(String subject) {
        final var consumer = "receive-failure-" + UUID.randomUUID();
        client.consumerManagement(STREAM).addIfAbsent(new ClientConsumerConfiguration(consumer, Set.of(subject)))
                .await().atMost(TIMEOUT);
        return consumer;
    }

    private <T> void publish(Message<T> message, String subject) {
        client.publish(message, STREAM, subject).await().atMost(TIMEOUT);
    }

    @SuppressWarnings("resource")
    private void publishRaw(String subject, String type, String payload) throws Exception {
        final var headers = new Headers();
        headers.put(TYPE_HEADER, List.of(type));
        client.nativeConnection().jetStream().publish(NatsMessage.builder()
                .subject(subject)
                .headers(headers)
                .data(payload.getBytes(StandardCharsets.UTF_8))
                .build());
    }

    private void ack(Message<?> message) {
        Uni.createFrom().completionStage(message.ack()).await().atMost(TIMEOUT);
    }

    /** Every message was either acknowledged or terminated, so none is pending or awaiting acknowledgement. */
    private void assertNothingPending(String consumer) {
        Awaitility.await().atMost(TIMEOUT).untilAsserted(() -> {
            final var info = client.consumerManagement(STREAM).consumer(consumer).await().atMost(TIMEOUT);
            assertThat(info.pending()).isZero();
            assertThat(info.acknowledgePending()).isZero();
        });
    }
}
