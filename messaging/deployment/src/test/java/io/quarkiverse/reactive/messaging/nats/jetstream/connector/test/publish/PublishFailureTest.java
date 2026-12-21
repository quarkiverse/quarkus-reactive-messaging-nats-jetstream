package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.publish;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * An outgoing channel whose publishes fail, here because the stream no longer stores its subject, must not report
 * ready.
 */
class PublishFailureTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, PublishFailureBean.class))
            .withConfiguration("""
                    quarkus.messaging.nats.streams.publish-failure.name=publish-failure
                    quarkus.messaging.nats.streams.publish-failure.subjects=publish-failure.data,publish-failure.other
                    mp.messaging.outgoing.publish-failure-out.connector=quarkus-jetstream
                    mp.messaging.outgoing.publish-failure-out.stream=publish-failure
                    mp.messaging.outgoing.publish-failure-out.subject=publish-failure.data
                    mp.messaging.outgoing.publish-failure-out.retry-backoff=100
                    """);

    @Inject
    PublishFailureBean bean;

    @Inject
    Client client;

    @Test
    void readinessGoesDownWhenPublishesFail() {
        Readiness.awaitReady();
        bean.send("stored").toCompletableFuture().join();

        client.streamManagement().removeSubject("publish-failure", "publish-failure.data").await()
                .atMost(Duration.ofSeconds(10));

        assertThat(bean.send("lost").toCompletableFuture()).failsWithin(Duration.ofSeconds(10));
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200))
                .until(() -> given().when().get("/q/health/ready").statusCode() == 503);
    }
}
