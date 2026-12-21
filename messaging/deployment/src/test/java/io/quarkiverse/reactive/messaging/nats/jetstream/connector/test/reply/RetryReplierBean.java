package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import java.util.concurrent.atomic.AtomicInteger;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;

import io.smallrye.mutiny.Uni;

/**
 * Replier that ignores the first request it receives and echoes every later one, so the first attempt of a request
 * times out and a retry gets a reply.
 */
@ApplicationScoped
public class RetryReplierBean {
    private final AtomicInteger received = new AtomicInteger();

    @Channel("retry-replies-out")
    Emitter<String> replies;

    @Incoming("retry-in")
    public Uni<Void> reply(Message<String> msg) {
        if (received.getAndIncrement() == 0) {
            return Uni.createFrom().completionStage(msg.ack());
        }
        replies.send(Message.of("echo:" + msg.getPayload()).withMetadata(msg.getMetadata()));
        return Uni.createFrom().completionStage(msg.ack());
    }
}
