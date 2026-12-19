package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.retry;

import java.util.concurrent.CompletionStage;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;

@ApplicationScoped
public class RetryGrowthBean {

    @Incoming("retry-growth")
    public CompletionStage<Void> receive(Message<String> message) {
        return message.ack();
    }
}
