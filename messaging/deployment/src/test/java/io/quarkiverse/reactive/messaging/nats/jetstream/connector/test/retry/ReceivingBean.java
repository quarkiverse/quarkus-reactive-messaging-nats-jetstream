package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.retry;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;

@ApplicationScoped
public class ReceivingBean {
    private final List<String> received = new CopyOnWriteArrayList<>();

    @Incoming("retry")
    public void receive(String payload) {
        received.add(payload);
    }

    public List<String> received() {
        return received;
    }
}
