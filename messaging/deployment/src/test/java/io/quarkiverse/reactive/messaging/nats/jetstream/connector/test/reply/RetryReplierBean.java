package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.MessageHeaders;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.PublishHeaders;
import io.smallrye.mutiny.Uni;

/**
 * Replier for 'retry' requests: ignores the first request it receives and echoes every later one, so that only a
 * retried request can be answered. Records the correlation id of every request it receives.
 */
@ApplicationScoped
public class RetryReplierBean {
    private final List<String> correlationIds = new CopyOnWriteArrayList<>();

    @Inject
    Client client;

    @Incoming("retry-in")
    public Uni<Void> reply(Message<String> request) {
        final var correlationId = request.getMetadata(MessageHeaders.class).flatMap(MessageHeaders::correlationId)
                .orElseThrow();
        final var first = correlationIds.isEmpty();
        correlationIds.add(correlationId);
        final Uni<Void> reply = first ? Uni.createFrom().voidItem() : publishReply(correlationId, request.getPayload());
        return reply.chain(() -> Uni.createFrom().completionStage(request.ack()));
    }

    public List<String> correlationIds() {
        return List.copyOf(correlationIds);
    }

    private Uni<Void> publishReply(String correlationId, String payload) {
        final var headers = PublishHeaders.of();
        headers.setCorrelationId(correlationId);
        return client.publish(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of("echo:" + payload,
                Metadata.of(headers)), "rr", "retry.replies").replaceWithVoid();
    }
}
