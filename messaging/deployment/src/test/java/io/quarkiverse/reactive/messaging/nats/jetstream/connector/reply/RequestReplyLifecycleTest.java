package io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.api.Consumer;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * Resetting a request/reply emitter deletes its reply consumer, and closing it fails outstanding requests.
 */
class RequestReplyLifecycleTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .withConfiguration("""
                    quarkus.messaging.nats.streams.rr-lifecycle.name=rr-lifecycle
                    quarkus.messaging.nats.streams.rr-lifecycle.subjects=lifecycle,lifecycle.replies
                    mp.messaging.outgoing.lifecycle-reset.connector=quarkus-jetstream
                    mp.messaging.outgoing.lifecycle-reset.stream=rr-lifecycle
                    mp.messaging.outgoing.lifecycle-reset.subject=lifecycle
                    mp.messaging.outgoing.lifecycle-reset.reply.timeout=500
                    mp.messaging.outgoing.lifecycle-close.connector=quarkus-jetstream
                    mp.messaging.outgoing.lifecycle-close.stream=rr-lifecycle
                    mp.messaging.outgoing.lifecycle-close.subject=lifecycle
                    mp.messaging.outgoing.lifecycle-close.reply.timeout=30000
                    """);

    @Inject
    @Channel("lifecycle-reset")
    RequestReply<String, String> resetRequestor;

    @Inject
    @Channel("lifecycle-close")
    RequestReply<String, String> closeRequestor;

    @Inject
    Client client;

    @Test
    void resetDeletesReplyConsumer() {
        // Nobody replies: the request times out, but its reply consumer has been created
        final var result = resetRequestor.request("reset").onFailure().recoverWithNull().await()
                .atMost(Duration.ofSeconds(30));
        assertThat(result).isNull();
        assertThat(replyConsumers("rr-reply-lifecycle-reset-")).hasSize(1);

        ((RequestReplyImpl<?, ?>) resetRequestor).reset();

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(replyConsumers("rr-reply-lifecycle-reset-")).isEmpty());
    }

    @Test
    void closeFailsOutstandingRequests() throws Exception {
        final var result = new CompletableFuture<String>();
        closeRequestor.request("close").subscribe().with(result::complete, result::completeExceptionally);
        await().atMost(Duration.ofSeconds(10)).until(() -> closeRequestor.getPendingReplies().size() == 1);

        ((RequestReplyImpl<?, ?>) closeRequestor).close();

        assertThat(result).failsWithin(5, TimeUnit.SECONDS).withThrowableThat()
                .havingCause().isInstanceOf(IllegalStateException.class);
        await().atMost(Duration.ofSeconds(5)).until(() -> closeRequestor.getPendingReplies().isEmpty());
    }

    private List<String> replyConsumers(String prefix) {
        return client.consumerManagement("rr-lifecycle").consumers().map(Consumer::name)
                .filter(name -> name.startsWith(prefix))
                .collect().asList().await().atMost(Duration.ofSeconds(10));
    }
}
