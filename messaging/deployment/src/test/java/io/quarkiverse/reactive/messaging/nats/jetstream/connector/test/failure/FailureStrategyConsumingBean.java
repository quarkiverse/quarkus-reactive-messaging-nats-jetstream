package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.failure;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.message.IncomingMessageMetadata;
import io.smallrye.common.annotation.Blocking;

@ApplicationScoped
public class FailureStrategyConsumingBean {
    private final Map<String, List<String>> deliveries = new ConcurrentHashMap<>();

    /**
     * Rejects the first delivery of a message and accepts the next one.
     */
    @Incoming("nak")
    public CompletionStage<Void> nak(Message<String> message) {
        if (record("nak", message) == 1) {
            return message.nack(new IllegalStateException("rejected"));
        }
        return message.ack();
    }

    @Incoming("term")
    public CompletionStage<Void> term(Message<String> message) {
        record("term", message);
        return message.nack(new IllegalStateException("rejected"));
    }

    @Incoming("term-call")
    public CompletionStage<Void> termCall(Message<String> message) {
        record("term-call", message);
        return message.getMetadata(IncomingMessageMetadata.class).orElseThrow().term();
    }

    /**
     * Takes three times the consumer's ack wait to process a message, reporting progress meanwhile.
     */
    @Incoming("in-progress")
    @Blocking
    public CompletionStage<Void> inProgress(Message<String> message) throws InterruptedException {
        record("in-progress", message);
        final var metadata = message.getMetadata(IncomingMessageMetadata.class).orElseThrow();
        final var until = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (System.nanoTime() < until) {
            Thread.sleep(250);
            metadata.inProgress().toCompletableFuture().join();
        }
        return message.ack();
    }

    private int record(String channel, Message<String> message) {
        final var channelDeliveries = deliveries.computeIfAbsent(channel, key -> new CopyOnWriteArrayList<>());
        channelDeliveries.add(message.getPayload());
        return (int) channelDeliveries.stream().filter(message.getPayload()::equals).count();
    }

    public List<String> deliveries(String channel) {
        return deliveries.getOrDefault(channel, List.of());
    }
}
