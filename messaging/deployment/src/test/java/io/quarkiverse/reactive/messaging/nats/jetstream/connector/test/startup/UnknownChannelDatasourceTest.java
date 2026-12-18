package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * A channel whose {@code datasource} attribute names a datasource unknown at build time fails startup with a message
 * naming the datasource.
 */
public class UnknownChannelDatasourceTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClasses(StringProducingBean.class))
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("mp.messaging.outgoing.out.connector", "quarkus-jetstream")
            .overrideConfigKey("mp.messaging.outgoing.out.stream", "startup")
            .overrideConfigKey("mp.messaging.outgoing.out.subject", "startup")
            .overrideConfigKey("mp.messaging.outgoing.out.datasource", "missing")
            .assertException(failure -> assertThat(Throwables.messages(failure))
                    .anyMatch(message -> message.contains("Unknown datasource: missing")
                            && message.contains("build time")));

    @Test
    void failsStartup() {
        fail("Startup should have failed");
    }
}
