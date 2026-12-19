package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.outgoing;

import java.util.stream.IntStream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.OnOverflow;
import org.eclipse.microprofile.reactive.messaging.Outgoing;

import io.smallrye.mutiny.Multi;

@ApplicationScoped
public class OutgoingBurst {
    public static final int SIZE = 1000;

    @Inject
    @Channel("burst-emitter")
    @OnOverflow(OnOverflow.Strategy.UNBOUNDED_BUFFER)
    Emitter<String> emitter;

    /**
     * A stream that emits as fast as it is requested to.
     */
    @Outgoing("burst-stream")
    public Multi<String> stream() {
        return Multi.createFrom().items(IntStream.range(0, SIZE).mapToObj(String::valueOf));
    }

    public Emitter<String> emitter() {
        return emitter;
    }
}
