package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Outgoing;

import io.smallrye.mutiny.Uni;

/**
 * Replier for the late-coverage requestor: only the 'fail-replies-out' channel subject covers its reply subject, so the
 * incoming metadata carried over routes the reply there.
 */
@ApplicationScoped
public class FailReplierBean {

    @Incoming("fail-replies-in")
    @Outgoing("fail-replies-out")
    public Uni<Message<String>> reply(Message<String> msg) {
        return Uni.createFrom().completionStage(msg.ack())
                .chain(() -> Uni.createFrom().item(
                        Message.of("echo:" + msg.getPayload()).withMetadata(msg.getMetadata())));
    }
}
