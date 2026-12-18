package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import java.time.Duration;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.fetch.ConsumerConfiguration;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * An incoming channel whose consumer does not exist on the server still starts, and picks the consumer up once
 * another system creates it.
 */
public class AbsentConsumerTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(StringConsumingBean.class, Readiness.class, ConsumerConfiguration.class))
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("quarkus.messaging.nats.streams.absent.name", "absent")
            .overrideConfigKey("quarkus.messaging.nats.streams.absent.subjects", "absent")
            .overrideConfigKey("mp.messaging.incoming.in.connector", "quarkus-jetstream")
            .overrideConfigKey("mp.messaging.incoming.in.stream", "absent")
            .overrideConfigKey("mp.messaging.incoming.in.consumer", "absent-consumer")
            .overrideConfigKey("mp.messaging.incoming.in.retry-backoff", "100");

    @Inject
    Client client;

    @Test
    void startsAndPicksUpTheConsumerOnceCreated() {
        client.consumerManagement("absent").addIfAbsent(new ConsumerConfiguration("absent-consumer", "absent"))
                .await().atMost(Duration.ofSeconds(30));

        Readiness.awaitReady("in");
    }
}
