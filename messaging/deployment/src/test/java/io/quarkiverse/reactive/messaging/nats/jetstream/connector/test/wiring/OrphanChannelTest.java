package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.wiring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * Channels configured without a {@code connector} attribute are attached to this connector by Quarkus, because it is
 * the only connector, and must be served by the connector.
 */
class OrphanChannelTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, WiringBean.class))
            .withConfiguration("""
                    quarkus.messaging.nats.streams.orphan.name=orphan
                    quarkus.messaging.nats.streams.orphan.subjects=orphan-values
                    quarkus.messaging.nats.consumers.orphan-consumer.stream=orphan
                    quarkus.messaging.nats.consumers.orphan-consumer.name=orphan-consumer
                    quarkus.messaging.nats.consumers.orphan-consumer.filter-subject=orphan-values
                    quarkus.messaging.nats.consumers.orphan-consumer.durable=true
                    mp.messaging.outgoing.wiring-out.stream=orphan
                    mp.messaging.outgoing.wiring-out.subject=orphan-values
                    mp.messaging.incoming.wiring-in.stream=orphan
                    mp.messaging.incoming.wiring-in.consumer=orphan-consumer
                    """);

    @Inject
    WiringBean bean;

    @Test
    void servesChannelsWithoutConnectorAttribute() throws Exception {
        Readiness.awaitReady();

        bean.send("orphan").toCompletableFuture().get(30, TimeUnit.SECONDS);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(bean.values()).contains("orphan"));
    }
}
