package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.failure;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;

@ApplicationScoped
public class FailingConsumingBean {
    private final List<String> rejected = new CopyOnWriteArrayList<>();
    private final List<String> untyped = new CopyOnWriteArrayList<>();
    private final List<String> typed = new CopyOnWriteArrayList<>();

    @Incoming("fail")
    public CompletionStage<Void> fail(Message<String> message) {
        rejected.add(message.getPayload());
        return message.nack(new IllegalStateException("rejected"));
    }

    @Incoming("fail-untyped")
    public CompletionStage<Void> failUntyped(Message<Object> message) {
        untyped.add(String.valueOf(message.getPayload()));
        return message.ack();
    }

    @Incoming("fail-typed")
    public CompletionStage<Void> failTyped(Message<FailData> message) {
        typed.add(String.valueOf(message.getPayload()));
        return message.ack();
    }

    public List<String> typed() {
        return typed;
    }

    public List<String> rejected() {
        return rejected;
    }

    public List<String> untyped() {
        return untyped;
    }
}
