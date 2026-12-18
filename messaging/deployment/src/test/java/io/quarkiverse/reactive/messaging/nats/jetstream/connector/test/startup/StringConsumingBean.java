package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;

@ApplicationScoped
public class StringConsumingBean {

    @Incoming("in")
    public void consume(String content) {
    }
}
