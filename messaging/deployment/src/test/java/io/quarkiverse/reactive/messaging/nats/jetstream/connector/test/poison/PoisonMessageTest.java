package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.poison;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.TestSpanExporter;
import io.quarkus.test.QuarkusExtensionTest;
import io.restassured.RestAssured;

/**
 * A message an incoming channel cannot deserialize is terminated on its own, and one whose payload type it cannot resolve
 * goes through the channel's failure strategy: the channel stays healthy and keeps delivering the messages after it.
 */
class PoisonMessageTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String STREAM = "test-poison";
    private static final AttributeKey<String> MESSAGING_DESTINATION = AttributeKey.stringKey("messaging.destination.name");

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, TestSpanExporter.class, Data.class, PoisonConsumingBean.class))
            .withConfigurationResource("application-poison.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @Inject
    PoisonConsumingBean bean;

    @Inject
    TestSpanExporter spanExporter;

    @BeforeEach
    void setup() {
        Readiness.awaitReady();
        spanExporter.reset();
    }

    @Test
    void undeserializableMessageIsTerminatedAndTheChannelKeepsDelivering() throws Exception {
        publishRaw("poison-typed", Data.class.getName(), "not json");
        client.publish(Message.of(new Data("after")), STREAM, "poison-typed").await().atMost(TIMEOUT);

        await().atMost(TIMEOUT).until(() -> bean.typed().contains(new Data("after").toString()));
        assertThat(bean.typed()).containsExactly(new Data("after").toString());
        assertNothingPending("typed-consumer");
        RestAssured.get("/q/health").then().statusCode(200);
        assertFailedProcessSpanEnded("poison-typed");
    }

    @Test
    void configuredPayloadTypeIgnoresTheTypeHeader() throws Exception {
        publishRaw("poison-typed", "java.io.File", "{\"value\":\"configured\"}");

        await().atMost(TIMEOUT).until(() -> bean.typed().contains(new Data("configured").toString()));
        assertNothingPending("typed-consumer");
    }

    @Test
    void typeHeaderNotAllowedGoesThroughTheDefaultFailureStrategyAndTheChannelKeepsDelivering() throws Exception {
        publishRaw("poison-header-nak", "java.io.File", "\"/tmp\"");
        client.publish(Message.of(new Data("allowed")), STREAM, "poison-header-nak").await().atMost(TIMEOUT);

        await().atMost(TIMEOUT).until(() -> bean.headerNak().contains(new Data("allowed").toString()));
        assertThat(bean.headerNak()).doesNotContain("/tmp");
        // nak'd, so redelivered (up to max-deliver), rather than terminated
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(
                client.consumerManagement(STREAM).consumer("header-nak-consumer").await().atMost(TIMEOUT).delivered()
                        .consumerSequence())
                .isGreaterThanOrEqualTo(4));
        RestAssured.get("/q/health").then().statusCode(200);
    }

    @Test
    void typeHeaderNotAllowedIsTerminatedWithTheTermFailureStrategy() throws Exception {
        publishRaw("poison-header-term", "java.io.File", "\"/tmp\"");
        client.publish(Message.of(new Data("allowed")), STREAM, "poison-header-term").await().atMost(TIMEOUT);

        await().atMost(TIMEOUT).until(() -> bean.headerTerm().contains(new Data("allowed").toString()));
        assertThat(bean.headerTerm()).doesNotContain("/tmp");
        assertNothingPending("header-term-consumer");
        assertThat(client.consumerManagement(STREAM).consumer("header-term-consumer").await().atMost(TIMEOUT).delivered()
                .consumerSequence()).isEqualTo(2);
    }

    @Test
    void nullPayloadIsReceivedAsNull() {
        client.publish(Message.of(null), STREAM, "poison-untyped").await().atMost(TIMEOUT);

        await().atMost(TIMEOUT).until(() -> bean.untyped().contains("null"));
        assertNothingPending("untyped-consumer");
    }

    @SuppressWarnings("resource")
    private void publishRaw(String subject, String type, String payload) throws Exception {
        final var headers = new Headers();
        headers.put(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Headers.MESSAGE_TYPE_HEADER,
                List.of(type));
        client.nativeConnection().jetStream().publish(NatsMessage.builder()
                .subject(subject)
                .headers(headers)
                .data(payload.getBytes(StandardCharsets.UTF_8))
                .build());
    }

    private void assertNothingPending(String consumer) {
        await().atMost(TIMEOUT).untilAsserted(() -> {
            final var info = client.consumerManagement(STREAM).consumer(consumer).await().atMost(TIMEOUT);
            assertThat(info.pending()).isZero();
            assertThat(info.acknowledgePending()).isZero();
        });
    }

    private void assertFailedProcessSpanEnded(String subject) {
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(spanExporter.getFinishedSpanItems())
                .anySatisfy(span -> {
                    assertThat(span.getKind()).isEqualTo(SpanKind.CONSUMER);
                    assertThat(span.getAttributes().get(MESSAGING_DESTINATION)).isEqualTo(subject);
                    assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
                }));
    }
}
