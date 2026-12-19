package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.failure;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * An incoming channel with the {@code fail} failure strategy fails on a message the application nacks, or whose payload
 * type cannot be resolved: it stops delivering messages, reports itself down, and leaves the message to be redelivered
 * rather than terminating it. A message that cannot be deserialized fails the channel too, but is terminated.
 */
class FailStrategyTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String STREAM = "test-fail-strategy";

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, FailingConsumingBean.class, FailData.class))
            .withConfigurationResource("application-fail-strategy.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @Inject
    FailingConsumingBean bean;

    @Test
    void rejectedMessageFailsTheChannel() throws InterruptedException {
        Readiness.awaitReady("fail");
        publish("fail-rejected", "first");
        await().atMost(TIMEOUT).until(() -> bean.rejected().contains("first"));
        awaitDown("fail");

        publish("fail-rejected", "second");
        Thread.sleep(2000);
        assertThat(bean.rejected()).containsExactly("first");
        assertNotTerminated("fail-consumer");
    }

    @Test
    void unresolvableTypeFailsTheChannel() throws Exception {
        Readiness.awaitReady("fail-untyped");
        publishRaw("fail-untyped", "java.io.File", "\"/tmp\"");
        awaitDown("fail-untyped");

        publish("fail-untyped", "after");
        Thread.sleep(2000);
        assertThat(bean.untyped()).isEmpty();
        assertNotTerminated("fail-untyped-consumer");
    }

    @Test
    void undeserializablePayloadIsTerminatedAndFailsTheChannel() throws Exception {
        Readiness.awaitReady("fail-typed");
        publishRaw("fail-typed", FailData.class.getName(), "not json");
        awaitDown("fail-typed");

        assertThat(bean.typed()).isEmpty();
        // A terminated message counts as acknowledged
        await().atMost(TIMEOUT).untilAsserted(() -> {
            final var info = client.consumerManagement(STREAM).consumer("fail-typed-consumer").await().atMost(TIMEOUT);
            assertThat(info.ackFloor().streamSequence()).isEqualTo(info.delivered().streamSequence()).isPositive();
        });
    }

    private void publish(String subject, String payload) {
        client.publish(Message.of(payload), STREAM, subject).await().atMost(TIMEOUT);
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

    private static void awaitDown(String channel) {
        for (final var check : List.of("/q/health/ready", "/q/health/live")) {
            await().atMost(TIMEOUT).until(() -> {
                final List<Map<String, Object>> data = given().when().get(check).jsonPath().getList("checks.data");
                return data.stream().anyMatch(
                        entry -> entry != null && String.valueOf(entry.get(channel)).startsWith("[KO]"));
            });
        }
    }

    /**
     * A terminated message counts as acknowledged; a nacked one does not.
     */
    private void assertNotTerminated(String consumer) {
        final var info = client.consumerManagement(STREAM).consumer(consumer).await().atMost(TIMEOUT);
        assertThat(info.delivered().streamSequence()).isPositive();
        assertThat(info.ackFloor().streamSequence()).isZero();
    }
}
