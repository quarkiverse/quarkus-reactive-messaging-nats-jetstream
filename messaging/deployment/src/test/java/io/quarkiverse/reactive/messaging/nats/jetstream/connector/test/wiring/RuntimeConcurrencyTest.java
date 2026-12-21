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
 * The {@code concurrency} of an incoming channel only set at runtime is not known when the processor beans are
 * registered at build time; the connector must still serve the {@code channel$index} copies SmallRye asks for.
 */
class RuntimeConcurrencyTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, WiringBean.class))
            .withConfiguration("""
                    quarkus.messaging.nats.streams.runtime-concurrency.name=runtime-concurrency
                    quarkus.messaging.nats.streams.runtime-concurrency.subjects=runtime-concurrency-values
                    quarkus.messaging.nats.consumers.runtime-concurrency-consumer.stream=runtime-concurrency
                    quarkus.messaging.nats.consumers.runtime-concurrency-consumer.name=runtime-concurrency-consumer
                    quarkus.messaging.nats.consumers.runtime-concurrency-consumer.filter-subject=runtime-concurrency-values
                    quarkus.messaging.nats.consumers.runtime-concurrency-consumer.durable=true
                    mp.messaging.outgoing.wiring-out.connector=quarkus-jetstream
                    mp.messaging.outgoing.wiring-out.stream=runtime-concurrency
                    mp.messaging.outgoing.wiring-out.subject=runtime-concurrency-values
                    mp.messaging.incoming.wiring-in.connector=quarkus-jetstream
                    mp.messaging.incoming.wiring-in.stream=runtime-concurrency
                    mp.messaging.incoming.wiring-in.consumer=runtime-concurrency-consumer
                    """)
            .withRuntimeConfiguration("""
                    mp.messaging.incoming.wiring-in.concurrency=2
                    """);

    @Inject
    WiringBean bean;

    @Test
    void servesConcurrentCopiesConfiguredAtRuntime() throws Exception {
        Readiness.awaitReady("wiring-in$1", "wiring-in$2");

        bean.send("concurrent").toCompletableFuture().get(30, TimeUnit.SECONDS);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(bean.values()).contains("concurrent"));
    }
}
