package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

@ApplicationScoped
public class StringProducingBean {

    @Inject
    @Channel("out")
    Emitter<String> emitter;

    public void send(String content) {
        emitter.send(content);
    }
}
