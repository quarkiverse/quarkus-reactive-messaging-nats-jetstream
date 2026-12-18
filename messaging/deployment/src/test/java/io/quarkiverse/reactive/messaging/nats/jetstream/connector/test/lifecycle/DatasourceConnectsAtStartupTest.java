package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * In an application with the messaging extension, a named datasource used by no channel and without configured
 * resources still connects at startup, so an unreachable server fails the deployment.
 */
public class DatasourceConnectsAtStartupTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.messaging.nats.data-sources.unused.connection.servers", "nats://localhost:1")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.unused.connection.timeout", "1s")
            .assertException(failure -> assertThat(failure).hasStackTraceContaining("datasource unused"));

    @Test
    void startupFails() {
        fail("Startup should have failed");
    }
}
