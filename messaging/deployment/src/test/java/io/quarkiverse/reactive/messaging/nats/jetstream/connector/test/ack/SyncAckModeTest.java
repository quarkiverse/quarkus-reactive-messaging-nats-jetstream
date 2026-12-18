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
 * By default ({@code ack-mode=sync}) a completed acknowledgement means the server has confirmed it: an
 * acknowledgement the server cannot confirm fails instead of completing.
 */
public class SyncAckModeTest {
    private static final RestartableNatsServer nats = RestartableNatsServer.shared("ack-sync");

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, HoldingBean.class, RestartableNatsServer.class))
            .withConfigurationResource("application-ack.properties")
            .overrideConfigKey("quarkus.messaging.nats.connection.servers", nats.url())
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
    void acknowledgementCompletesOnlyOnceTheServerConfirmsIt() {
        client.publish(Message.of("confirmed"), "ack-test", "ack").await().atMost(Duration.ofSeconds(10));
        await().atMost(Duration.ofSeconds(30)).until(() -> received("confirmed"));
        final var confirmed = bean.received().orElseThrow().ack().toCompletableFuture();
        await().atMost(Duration.ofSeconds(5)).until(confirmed::isDone);
        assertThat(confirmed).isCompleted();

        client.publish(Message.of("unconfirmed"), "ack-test", "ack").await().atMost(Duration.ofSeconds(10));
        await().atMost(Duration.ofSeconds(30)).until(() -> received("unconfirmed"));

        nats.stopServer();
        try {
            final var ack = bean.received().orElseThrow().ack().toCompletableFuture();
            await().atMost(Duration.ofSeconds(15)).until(ack::isDone);
            assertThat(ack).isCompletedExceptionally();
        } finally {
            nats.startServer();
        }
    }

    private boolean received(String payload) {
        return bean.received().map(message -> payload.equals(message.getPayload())).orElse(false);
    }
}
