package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.Uni;

/**
 * Receiving the next message asks the server for the consumer info once, when the consumer context is created, and
 * not again for the message.
 */
public class ConsumerNextTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(
                    () -> ShrinkWrap.create(JavaArchive.class).addClasses(Data.class, ClientConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties");

    @Inject
    Client client;

    @Test
    void nextRequestsConsumerInfoOnce() throws Exception {
        final var subject = "client-test.next-requests";
        client.consumerManagement("client-test")
                .addIfAbsent(new ClientConsumerConfiguration("next-requests", Set.of(subject)))
                .await().atMost(TIMEOUT);
        client.publish(Message.of(new Data("next")), "client-test", subject).await().atMost(TIMEOUT);

        // the connection receives the JetStream API requests it sends itself, as it does not disable echo
        final var connection = client.nativeConnection();
        final var consumerInfoRequests = new AtomicInteger();
        final var dispatcher = connection.createDispatcher(message -> consumerInfoRequests.incrementAndGet());
        dispatcher.subscribe("$JS.API.CONSUMER.INFO.client-test.next-requests");
        connection.flush(TIMEOUT);
        try {
            final var received = client.next("client-test", "next-requests", TIMEOUT, Data.class).await().atMost(TIMEOUT);
            assertThat(received.getPayload()).isEqualTo(new Data("next"));
            Uni.createFrom().completionStage(received.ack()).await().atMost(TIMEOUT);
            connection.flush(TIMEOUT);

            // the echoed requests reach the dispatcher asynchronously: give a late one the time to show up
            Awaitility.await().pollDelay(Duration.ofMillis(500)).atMost(TIMEOUT)
                    .untilAsserted(() -> assertThat(consumerInfoRequests).hasValue(1));
        } finally {
            connection.closeDispatcher(dispatcher);
        }
    }
}
