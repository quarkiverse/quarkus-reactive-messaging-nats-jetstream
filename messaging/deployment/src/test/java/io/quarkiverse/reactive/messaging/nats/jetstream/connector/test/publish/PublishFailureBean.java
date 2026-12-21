package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.publish;

import java.util.concurrent.CompletionStage;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

@ApplicationScoped
public class PublishFailureBean {

    @Channel("publish-failure-out")
    Emitter<String> emitter;

    public CompletionStage<Void> send(String value) {
        return emitter.send(value);
    }
}
