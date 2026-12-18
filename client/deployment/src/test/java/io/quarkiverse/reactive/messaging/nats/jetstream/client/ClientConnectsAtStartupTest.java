package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * Every {@link Client} connects at startup, so a datasource without configured resources whose server cannot be
 * reached fails the deployment instead of its first use.
 */
public class ClientConnectsAtStartupTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.messaging.nats.data-sources.idle.connection.servers", "nats://localhost:1")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.idle.connection.timeout", "1s")
            .assertException(failure -> assertThat(failure).hasStackTraceContaining("idle"));

    @Test
    void startupFails() {
        fail("Startup should have failed");
    }
}
