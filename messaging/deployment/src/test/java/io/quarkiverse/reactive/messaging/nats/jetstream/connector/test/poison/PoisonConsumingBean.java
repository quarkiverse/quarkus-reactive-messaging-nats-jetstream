package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.poison;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;

@ApplicationScoped
public class PoisonConsumingBean {
    private final List<Object> typed = new CopyOnWriteArrayList<>();
    private final List<Object> untyped = new CopyOnWriteArrayList<>();
    private final List<Object> headerNak = new CopyOnWriteArrayList<>();
    private final List<Object> headerTerm = new CopyOnWriteArrayList<>();

    @Incoming("typed")
    public CompletionStage<Void> typed(Message<Data> message) {
        typed.add(String.valueOf(message.getPayload()));
        return message.ack();
    }

    @Incoming("untyped")
    public CompletionStage<Void> untyped(Message<Object> message) {
        untyped.add(String.valueOf(message.getPayload()));
        return message.ack();
    }

    @Incoming("header-nak")
    public CompletionStage<Void> headerNak(Message<Object> message) {
        headerNak.add(String.valueOf(message.getPayload()));
        return message.ack();
    }

    @Incoming("header-term")
    public CompletionStage<Void> headerTerm(Message<Object> message) {
        headerTerm.add(String.valueOf(message.getPayload()));
        return message.ack();
    }

    public List<Object> headerNak() {
        return headerNak;
    }

    public List<Object> headerTerm() {
        return headerTerm;
    }

    public List<Object> typed() {
        return typed;
    }

    public List<Object> untyped() {
        return untyped;
    }
}
