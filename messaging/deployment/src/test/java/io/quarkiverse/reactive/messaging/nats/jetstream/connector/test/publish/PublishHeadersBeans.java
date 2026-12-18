package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.publish;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Outgoing;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply.RequestReply;

@ApplicationScoped
public class PublishHeadersBeans {

    @Inject
    @Channel("republished")
    Emitter<String> republished;

    @Inject
    @Channel("unchanged")
    Emitter<String> unchanged;

    @Inject
    @Channel("ph-requests")
    RequestReply<String, String> requestor;

    public Emitter<String> republished() {
        return republished;
    }

    public Emitter<String> unchanged() {
        return unchanged;
    }

    public RequestReply<String, String> requestor() {
        return requestor;
    }

    /** A replier in the documented shape: the incoming metadata, reply subject included, is carried over. */
    @Incoming("ph-replier-in")
    @Outgoing("ph-replier-out")
    public String reply(String request) {
        return "reply:" + request;
    }

    /** The same shape, but its outgoing channel subject does not cover the requestor's reply subject. */
    @Incoming("ph-forwarder-in")
    @Outgoing("ph-forwarder-out")
    public String forward(String request) {
        return "forwarded:" + request;
    }
}
