package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Outgoing;
import org.jboss.logging.Logger;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.MessageHeaders;
import io.smallrye.mutiny.Uni;

/**
 * Replier: consumes requests on 'orders' and echoes them, preserving the incoming message metadata so that the
 * requestor's advertised reply subject and correlation id drive auto-routing.
 */
@ApplicationScoped
public class ReplierBean {
    private static final Logger logger = Logger.getLogger(ReplierBean.class);

    @Incoming("replies-in")
    @Outgoing("replies-out")
    public Uni<Message<String>> reply(Message<String> msg) {
        logger.infof("Replying to request '%s' with correlation id '%s'", msg.getPayload(),
                msg.getMetadata(MessageHeaders.class).flatMap(MessageHeaders::correlationId).orElse("?"));
        return Uni.createFrom().completionStage(msg.ack())
                .chain(() -> Uni.createFrom().item(
                        Message.of("echo:" + msg.getPayload()).withMetadata(msg.getMetadata())));
    }

    /** Replier for the late-coverage requestor, whose reply subject only the 'fail-replies-out' channel covers. */
    @Incoming("fail-replies-in")
    @Outgoing("fail-replies-out")
    public Uni<Message<String>> replyFail(Message<String> msg) {
        return reply(msg);
    }

}
