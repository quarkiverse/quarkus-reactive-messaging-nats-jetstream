package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.outgoing;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Message;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.TestSpanExporter;
import io.quarkus.test.QuarkusExtensionTest;

public class OutgoingChannelTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, Readiness.class, OutgoingEmitters.class))
            .withConfigurationResource("application-outgoing.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    OutgoingEmitters emitters;

    @Inject
    Client client;

    @BeforeEach
    void ready() {
        Readiness.awaitReady("ordered", "concurrent", "failing");
    }

    @Test
    void messagesAreStoredInSendOrderByDefault() throws Exception {
        final var sent = IntStream.range(0, 200).mapToObj(String::valueOf).toList();
        final var acks = new ArrayList<CompletableFuture<Void>>();
        for (String payload : sent) {
            final var ack = new CompletableFuture<Void>();
            acks.add(ack);
            emitters.ordered().send(Message.of(payload)
                    .withAck(() -> {
                        ack.complete(null);
                        return CompletableFuture.completedFuture(null);
                    })
                    .withNack(failure -> {
                        ack.completeExceptionally(failure);
                        return CompletableFuture.completedFuture(null);
                    }));
        }
        CompletableFuture.allOf(acks.toArray(CompletableFuture[]::new)).get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);

        assertThat(stored("ordered-reader", sent.size())).containsExactlyElementsOf(sent);
    }

    @Test
    void maxInflightAllowsConcurrentPublishing() throws Exception {
        // The first message stays in flight until its acknowledgement completes
        final var firstAcked = new CompletableFuture<Void>();
        final var releaseFirst = new CompletableFuture<Void>();
        emitters.concurrent().send(Message.of("first").withAck(() -> {
            firstAcked.complete(null);
            return releaseFirst;
        }));
        firstAcked.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);

        final var secondAcked = new CompletableFuture<Void>();
        emitters.concurrent().send(Message.of("second").withAck(() -> {
            secondAcked.complete(null);
            return CompletableFuture.completedFuture(null);
        }));

        try {
            secondAcked.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            assertThat(releaseFirst).isNotDone();
        } finally {
            releaseFirst.complete(null);
        }
    }

    @Test
    void readinessReflectsPublishFailuresAndRecovery() throws Exception {
        // Without a stream subject covering the channel subject, every publish fails
        client.streamManagement().removeSubject("outgoing", "failing").await().atMost(TIMEOUT);
        try {
            final var nacked = new CompletableFuture<Throwable>();
            emitters.failing().send(Message.of("lost").withNack(failure -> {
                nacked.complete(failure);
                return CompletableFuture.completedFuture(null);
            }));
            assertThat(nacked.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isNotNull();

            awaitChannel("failing", false);
        } finally {
            client.streamManagement().addSubject("outgoing", "failing").await().atMost(TIMEOUT);
        }

        awaitChannel("failing", true);
    }

    private static void awaitChannel(String channel, boolean ready) {
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(200)).until(() -> {
            final List<Map<String, Object>> data = given().when().get("/q/health/ready").jsonPath().getList("checks.data");
            return data.stream().anyMatch(entry -> entry != null && entry.containsKey(channel)
                    && String.valueOf(entry.get(channel)).startsWith("[OK]") == ready);
        });
    }

    private List<String> stored(String consumer, int count) {
        final var received = new ArrayList<String>();
        while (received.size() < count) {
            client.fetch("outgoing", consumer, Duration.ofSeconds(1), count - received.size(), String.class)
                    .onItem().call(message -> io.smallrye.mutiny.Uni.createFrom().completionStage(message.ack())
                            .replaceWith(message))
                    .subscribe().asStream()
                    .forEach(message -> received.add(message.getPayload()));
        }
        return received;
    }
}
