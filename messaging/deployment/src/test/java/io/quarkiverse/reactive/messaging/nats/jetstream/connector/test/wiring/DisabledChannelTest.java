package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.wiring;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * A channel disabled with {@code enabled=false} is never started, so it must not report health and keep the
 * application from becoming ready.
 */
class DisabledChannelTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClasses(WiringBean.class))
            .withConfiguration("""
                    quarkus.messaging.nats.streams.disabled.name=disabled
                    quarkus.messaging.nats.streams.disabled.subjects=disabled-values
                    quarkus.messaging.nats.consumers.disabled-consumer.stream=disabled
                    quarkus.messaging.nats.consumers.disabled-consumer.name=disabled-consumer
                    quarkus.messaging.nats.consumers.disabled-consumer.filter-subject=disabled-values
                    quarkus.messaging.nats.consumers.disabled-consumer.durable=true
                    mp.messaging.outgoing.wiring-out.connector=quarkus-jetstream
                    mp.messaging.outgoing.wiring-out.stream=disabled
                    mp.messaging.outgoing.wiring-out.subject=disabled-values
                    mp.messaging.incoming.wiring-in.connector=quarkus-jetstream
                    mp.messaging.incoming.wiring-in.stream=disabled
                    mp.messaging.incoming.wiring-in.consumer=disabled-consumer
                    mp.messaging.incoming.disabled-in.connector=quarkus-jetstream
                    mp.messaging.incoming.disabled-in.stream=disabled
                    mp.messaging.incoming.disabled-in.consumer=disabled-consumer
                    mp.messaging.incoming.disabled-in.enabled=false
                    """);

    @Test
    void disabledChannelDoesNotAffectReadiness() {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200))
                .until(() -> given().when().get("/q/health/ready").statusCode() == 200);
    }
}
