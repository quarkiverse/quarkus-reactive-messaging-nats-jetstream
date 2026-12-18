package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * An incoming channel always binds its consumer as pull, so a channel whose configured consumer is push fails
 * startup.
 */
public class PushConsumerTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClasses(StringConsumingBean.class))
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("quarkus.messaging.nats.streams.startup.name", "startup")
            .overrideConfigKey("quarkus.messaging.nats.streams.startup.subjects", "startup")
            .overrideConfigKey("quarkus.messaging.nats.consumers.push.stream", "startup")
            .overrideConfigKey("quarkus.messaging.nats.consumers.push.name", "push-consumer")
            .overrideConfigKey("quarkus.messaging.nats.consumers.push.durable", "true")
            .overrideConfigKey("quarkus.messaging.nats.consumers.push.push-options.deliver-subject", "push-deliver")
            .overrideConfigKey("mp.messaging.incoming.in.connector", "quarkus-jetstream")
            .overrideConfigKey("mp.messaging.incoming.in.stream", "startup")
            .overrideConfigKey("mp.messaging.incoming.in.consumer", "push-consumer")
            .assertException(failure -> assertThat(Throwables.messages(failure))
                    .anyMatch(message -> message.contains("push-consumer") && message.contains("push")
                            && message.contains("channel: in")));

    @Test
    void failsStartup() {
        fail("Startup should have failed");
    }
}
