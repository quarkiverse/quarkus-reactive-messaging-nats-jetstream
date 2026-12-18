package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * An incoming channel without a {@code consumer} fails startup instead of retrying forever.
 */
public class MissingConsumerTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClasses(StringConsumingBean.class))
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("quarkus.messaging.nats.streams.startup.name", "startup")
            .overrideConfigKey("quarkus.messaging.nats.streams.startup.subjects", "startup")
            .overrideConfigKey("mp.messaging.incoming.in.connector", "quarkus-jetstream")
            .overrideConfigKey("mp.messaging.incoming.in.stream", "startup")
            .assertException(failure -> assertThat(Throwables.messages(failure))
                    .anyMatch(message -> message.contains("Missing consumer for channel: in")));

    @Test
    void failsStartup() {
        fail("Startup should have failed");
    }
}
