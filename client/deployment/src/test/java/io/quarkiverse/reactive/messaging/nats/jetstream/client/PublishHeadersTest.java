package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.AcknowledgeMetadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.PublishHeaders;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.Uni;

/**
 * Publishing through the {@link Client} never changes the headers the caller passed in. A received request
 * republished by the caller goes to the requestor's reply subject, unless the caller sets a subject explicitly.
 */
public class PublishHeadersTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String STREAM = "publish-headers";

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .withConfigurationResource("application-publish-headers.properties");

    @Inject
    Client client;

    @Test
    void republishingTheSameMessageStoresItTwice() {
        final var message = Message.of("again", Metadata.of(PublishHeaders.of()));

        final var first = acknowledgement(client.publish(message, STREAM, "publish-headers.again").await().atMost(TIMEOUT));
        final var second = acknowledgement(client.publish(message, STREAM, "publish-headers.again").await().atMost(TIMEOUT));

        assertThat(second.duplicate()).isFalse();
        assertThat(second.sequenceNumber()).isGreaterThan(first.sequenceNumber());
    }

    @Test
    void headersPassedToPublishAreUnchanged() {
        final var headers = PublishHeaders.of();
        headers.put("custom", List.of("value"));
        final var before = new HashMap<>(headers);

        client.publish(Message.of("unchanged", Metadata.of(headers)), STREAM, "publish-headers.unchanged")
                .await().atMost(TIMEOUT);

        assertThat(headers).isEqualTo(before);
    }

    @Test
    void receivedRequestRepublishedGoesToTheReplySubject() {
        final var received = receiveRequest("reply", "publish-headers.replies");

        final var published = client.publish(Message.of("replied", received.getMetadata()), STREAM,
                "publish-headers.requests").await().atMost(TIMEOUT);

        assertThat(storedSubject(published)).isEqualTo("publish-headers.replies");
    }

    @Test
    void replySubjectWinsOverTheSubjectSetInPublishHeaders() {
        final var received = receiveRequest("forward", "publish-headers.replies");
        final var headers = PublishHeaders.of();
        headers.setSubject("publish-headers.forwarded");

        final var published = client.publish(
                Message.of("forwarded", received.getMetadata().with(headers)), STREAM, "publish-headers.*")
                .await().atMost(TIMEOUT);

        // As in 4.0.2: a propagated reply subject routes the message, whatever the publish headers say
        assertThat(storedSubject(published)).isEqualTo("publish-headers.replies");
    }

    private Message<String> receiveRequest(String payload, String replySubject) {
        final var headers = PublishHeaders.of();
        headers.setReplySubject(replySubject);
        client.publish(Message.of(payload, Metadata.of(headers)), STREAM, "publish-headers.requests").await()
                .atMost(TIMEOUT);
        final var received = client.next(STREAM, "publish-headers-requests", TIMEOUT, String.class).await()
                .atMost(TIMEOUT);
        assertThat(received.getPayload()).isEqualTo(payload);
        Uni.createFrom().completionStage(received.ack()).await().atMost(TIMEOUT);
        return received;
    }

    private String storedSubject(Message<?> published) {
        return client.streamManagement().message(STREAM, acknowledgement(published).sequenceNumber()).await()
                .atMost(TIMEOUT).subject().orElseThrow();
    }

    private static AcknowledgeMetadata acknowledgement(Message<?> published) {
        return published.getMetadata(AcknowledgeMetadata.class).orElseThrow();
    }
}
