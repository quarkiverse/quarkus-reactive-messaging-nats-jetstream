package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.publish;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Message;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.MessageMetadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.PublishHeaders;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.Uni;

/**
 * Publishing on an Outgoing channel never changes the headers the application passed in. A message carrying the
 * requestor's reply subject is routed there, unless its Outgoing channel sets reply.route=false.
 */
public class PublishHeadersTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class).addClasses(Readiness.class, PublishHeadersBeans.class))
            .withConfigurationResource("application-publish-headers.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    PublishHeadersBeans beans;

    @Inject
    Client client;

    @BeforeEach
    void ready() {
        Readiness.awaitReady("republished", "unchanged", "ph-requests", "ph-replier-in", "ph-replier-out",
                "ph-forwarder-in", "ph-forwarder-out");
    }

    @Test
    void republishingTheSameMessageStoresItTwice() throws Exception {
        final var message = Message.of("again", org.eclipse.microprofile.reactive.messaging.Metadata.of(PublishHeaders.of()));

        send(beans.republished()::send, message);
        send(beans.republished()::send, message);

        assertThat(stored("ph-republished-reader", 2)).containsExactly("again", "again");
    }

    @Test
    void headersPassedToPublishAreUnchanged() throws Exception {
        final var headers = PublishHeaders.of();
        headers.put("custom", List.of("value"));
        final var before = new HashMap<>(headers);

        send(beans.unchanged()::send,
                Message.of("unchanged", org.eclipse.microprofile.reactive.messaging.Metadata.of(headers)));

        assertThat(headers).isEqualTo(before);
    }

    @Test
    void requestHeadersAreUnchangedAndADefaultReplierReachesTheRequestor() {
        final var headers = PublishHeaders.of();
        headers.put("custom", List.of("value"));
        final var before = new HashMap<>(headers);

        final var reply = beans.requestor()
                .request(Message.of("hello", org.eclipse.microprofile.reactive.messaging.Metadata.of(headers)))
                .await().atMost(TIMEOUT);

        assertThat(reply.getPayload()).isEqualTo("reply:hello");
        assertThat(headers).isEqualTo(before);
    }

    @Test
    void aMessageProducedFromARequestIsPublishedToItsChannelSubjectWhenReplyRouteIsOff() {
        final var headers = PublishHeaders.of();
        headers.setReplySubject("ph.orders.replies");
        client.publish(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of("order",
                Metadata.of(headers)), "ph", "ph.orders").await().atMost(TIMEOUT);

        final var forwarded = client.next("ph", "ph-forwarded-reader", TIMEOUT, String.class).await().atMost(TIMEOUT);
        Uni.createFrom().completionStage(forwarded.ack()).await().atMost(TIMEOUT);

        assertThat(forwarded.getPayload()).isEqualTo("forwarded:order");
        final var sequence = forwarded.getMetadata(MessageMetadata.class).orElseThrow().streamSequence();
        assertThat(client.streamManagement().message("ph", sequence).await().atMost(TIMEOUT).subject())
                .contains("ph.forwarded");
    }

    private static void send(java.util.function.Consumer<Message<String>> emitter, Message<String> message)
            throws Exception {
        final var acked = new CompletableFuture<Void>();
        emitter.accept(message
                .withAck(() -> {
                    acked.complete(null);
                    return CompletableFuture.completedFuture(null);
                })
                .withNack(failure -> {
                    acked.completeExceptionally(failure);
                    return CompletableFuture.completedFuture(null);
                }));
        acked.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    private List<String> stored(String consumer, int count) {
        final var received = new ArrayList<String>();
        final var deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (received.size() < count && System.nanoTime() < deadline) {
            client.fetch("ph", consumer, Duration.ofSeconds(1), count - received.size(), String.class)
                    .onItem().call(message -> Uni.createFrom().completionStage(message.ack()).replaceWith(message))
                    .subscribe().asStream()
                    .forEach(message -> received.add(message.getPayload()));
        }
        return received;
    }
}
