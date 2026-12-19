package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * Resources declared for the default datasource need its connection, so declaring them without one fails startup
 * with a message naming the missing setting.
 */
public class DefaultDatasourceWithoutConnectionTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("quarkus.messaging.nats.devservices.enabled", "false")
            .overrideConfigKey("quarkus.messaging.nats.streams.unconnected.name", "unconnected")
            .overrideConfigKey("quarkus.messaging.nats.streams.unconnected.subjects", "unconnected")
            .assertException(failure -> assertThat(Throwables.messages(failure))
                    .anyMatch(message -> message.contains("No connection configured for datasource: default")
                            && message.contains("quarkus.messaging.nats.connection.servers")));

    @Test
    void failsStartup() {
        fail("Startup should have failed");
    }
}
