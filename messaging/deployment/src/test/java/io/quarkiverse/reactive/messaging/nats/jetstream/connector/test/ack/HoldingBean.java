package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.ack;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;

/**
 * Holds on to the received message without acknowledging it, so the test decides when it is acknowledged.
 */
@ApplicationScoped
public class HoldingBean {
    private final AtomicReference<Message<String>> received = new AtomicReference<>();

    @Incoming("ack")
    public CompletionStage<Void> receive(Message<String> message) {
        received.set(message);
        return CompletableFuture.completedFuture(null);
    }

    public Optional<Message<String>> received() {
        return Optional.ofNullable(received.get());
    }
}
