package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.config;

import static io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.config.MissingStreamAssertions.failsWithMissingStream;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Channel;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply.RequestReply;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * A request/reply channel without a {@code stream} fails startup with the same error as any other outgoing channel.
 */
class RequestReplyMissingStreamTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClasses(Requestor.class))
            .overrideConfigKey("mp.messaging.outgoing.no-stream-requests.connector", "quarkus-jetstream")
            .overrideConfigKey("mp.messaging.outgoing.no-stream-requests.subject", "orders")
            .assertException(failsWithMissingStream("no-stream-requests"));

    @Test
    void failsStartup() {
        fail("Startup should have failed");
    }

    @ApplicationScoped
    static class Requestor {
        @Inject
        @Channel("no-stream-requests")
        RequestReply<String, String> requestor;
    }
}
