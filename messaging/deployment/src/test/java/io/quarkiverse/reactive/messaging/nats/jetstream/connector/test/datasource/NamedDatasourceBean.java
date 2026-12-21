package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.datasource;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;

@ApplicationScoped
public class NamedDatasourceBean {
    private final List<String> received = new CopyOnWriteArrayList<>();

    @Inject
    @Channel("named-out")
    Emitter<String> emitter;

    @Incoming("named-in")
    public void consume(String payload) {
        received.add(payload);
    }

    public void send(String payload) {
        emitter.send(payload).toCompletableFuture().join();
    }

    public List<String> received() {
        return received;
    }
}
