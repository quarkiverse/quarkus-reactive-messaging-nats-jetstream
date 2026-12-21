package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.wiring;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;

@ApplicationScoped
public class WiringBean {
    private final List<String> values = new CopyOnWriteArrayList<>();

    @Channel("wiring-out")
    Emitter<String> emitter;

    @Incoming("wiring-in")
    public void consume(String value) {
        values.add(value);
    }

    public CompletionStage<Void> send(String value) {
        return emitter.send(value);
    }

    public List<String> values() {
        return List.copyOf(values);
    }
}
