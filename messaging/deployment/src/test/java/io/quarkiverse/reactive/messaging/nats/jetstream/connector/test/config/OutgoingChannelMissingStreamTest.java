package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.config;

import static io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.config.MissingStreamAssertions.failsWithMissingStream;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * An outgoing channel without a {@code stream} fails startup with a clear error naming the channel.
 */
class OutgoingChannelMissingStreamTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClasses(Sender.class))
            .overrideConfigKey("mp.messaging.outgoing.no-stream.connector", "quarkus-jetstream")
            .overrideConfigKey("mp.messaging.outgoing.no-stream.subject", "orders")
            .assertException(failsWithMissingStream("no-stream"));

    @Test
    void failsStartup() {
        fail("Startup should have failed");
    }

    @ApplicationScoped
    static class Sender {
        @Inject
        @Channel("no-stream")
        Emitter<String> emitter;
    }
}
