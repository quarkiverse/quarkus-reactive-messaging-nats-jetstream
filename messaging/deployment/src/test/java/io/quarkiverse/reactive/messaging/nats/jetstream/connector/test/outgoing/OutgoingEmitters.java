package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.outgoing;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

@ApplicationScoped
public class OutgoingEmitters {

    @Inject
    @Channel("ordered")
    Emitter<String> ordered;

    @Inject
    @Channel("concurrent")
    Emitter<String> concurrent;

    @Inject
    @Channel("failing")
    Emitter<String> failing;

    @Inject
    @Channel("stopping")
    Emitter<String> stopping;

    @Inject
    @Channel("limited")
    Emitter<String> limited;

    public Emitter<String> ordered() {
        return ordered;
    }

    public Emitter<String> concurrent() {
        return concurrent;
    }

    public Emitter<String> failing() {
        return failing;
    }

    public Emitter<String> limited() {
        return limited;
    }

    public Emitter<String> stopping() {
        return stopping;
    }
}
