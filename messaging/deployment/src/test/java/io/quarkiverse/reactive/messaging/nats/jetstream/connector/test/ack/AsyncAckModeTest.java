package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.ack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.TestSpanExporter;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.health.RestartableNatsServer;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * With {@code ack-mode=async} an acknowledgement completes without waiting for the server to confirm it
 * (fire-and-forget), even when the server is unreachable.
 */
public class AsyncAckModeTest {
    private static final RestartableNatsServer nats = RestartableNatsServer.shared("ack-async");

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, HoldingBean.class, RestartableNatsServer.class))
            .withConfigurationResource("application-ack.properties")
            .overrideConfigKey("quarkus.messaging.nats.connection.servers", nats.url())
            .overrideConfigKey("mp.messaging.incoming.ack.ack-mode", "async")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @Inject
    HoldingBean bean;

    @AfterAll
    static void stopNats() {
        nats.remove();
    }

    @Test
    void acknowledgementCompletesWithoutWaitingForTheServer() {
        client.publish(Message.of("unconfirmed"), "ack-test", "ack").await().atMost(Duration.ofSeconds(10));
        await().atMost(Duration.ofSeconds(30)).until(() -> bean.received().isPresent());

        nats.stopServer();
        try {
            final var ack = bean.received().orElseThrow().ack().toCompletableFuture();
            await().atMost(Duration.ofSeconds(5)).until(ack::isDone);
            assertThat(ack).isCompleted();
        } finally {
            nats.startServer();
        }
    }
}
