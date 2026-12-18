package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * Channels are discovered at build time (ADR 0001), so a channel configured only at runtime fails startup with a
 * message naming it.
 */
public class RuntimeOnlyChannelTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClasses(StringConsumingBean.class))
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("quarkus.messaging.nats.streams.startup.name", "startup")
            .overrideConfigKey("quarkus.messaging.nats.streams.startup.subjects", "startup")
            .overrideRuntimeConfigKey("mp.messaging.incoming.in.connector", "quarkus-jetstream")
            .overrideRuntimeConfigKey("mp.messaging.incoming.in.stream", "startup")
            .overrideRuntimeConfigKey("mp.messaging.incoming.in.consumer", "startup-consumer")
            .assertException(failure -> assertThat(Throwables.messages(failure))
                    .anyMatch(message -> message.contains("Unknown channel: in") && message.contains("build time")));

    @Test
    void failsStartup() {
        fail("Startup should have failed");
    }
}
