package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.failure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * What happens to a message the application rejects follows the incoming channel's failure strategy, and the
 * application can terminate a message or extend its ack wait itself.
 */
class FailureStrategyTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String STREAM = "test-failure-strategy";

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, FailureStrategyConsumingBean.class))
            .withConfigurationResource("application-failure-strategy.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @Inject
    FailureStrategyConsumingBean bean;

    @BeforeEach
    void setup() {
        Readiness.awaitReady();
    }

    @Test
    void nakStrategyRedeliversARejectedMessageByDefault() {
        publish("failure-nak", "nak-me");

        await().atMost(TIMEOUT).until(() -> bean.deliveries("nak").size() == 2);
        assertThat(bean.deliveries("nak")).containsExactly("nak-me", "nak-me");
        assertSettled("nak-consumer");
    }

    @Test
    void termStrategyTerminatesARejectedMessage() throws InterruptedException {
        publish("failure-term", "term-me");

        await().atMost(TIMEOUT).until(() -> bean.deliveries("term").size() == 1);
        assertSettled("term-consumer");
        // ack wait is one second: a message that was not terminated would have been redelivered by now
        Thread.sleep(2000);
        assertThat(bean.deliveries("term")).containsExactly("term-me");
    }

    @Test
    void termCallTerminatesTheMessage() throws InterruptedException {
        publish("failure-term-call", "term-call-me");

        await().atMost(TIMEOUT).until(() -> bean.deliveries("term-call").size() == 1);
        assertSettled("term-call-consumer");
        Thread.sleep(2000);
        assertThat(bean.deliveries("term-call")).containsExactly("term-call-me");
    }

    @Test
    void inProgressExtendsTheAckWait() {
        publish("failure-in-progress", "slow");

        await().atMost(TIMEOUT).untilAsserted(() -> {
            final var consumer = client.consumerManagement(STREAM).consumer("in-progress-consumer").await()
                    .atMost(TIMEOUT);
            assertThat(consumer.ackFloor().streamSequence()).isEqualTo(consumer.delivered().streamSequence());
            assertThat(consumer.delivered().streamSequence()).isPositive();
        });
        assertThat(bean.deliveries("in-progress")).containsExactly("slow");
        assertThat(client.consumerManagement(STREAM).consumer("in-progress-consumer").await().atMost(TIMEOUT)
                .redelivered()).isZero();
    }

    private void publish(String subject, String payload) {
        client.publish(Message.of(payload), STREAM, subject).await().atMost(TIMEOUT);
    }

    private void assertSettled(String consumer) {
        await().atMost(TIMEOUT).untilAsserted(() -> {
            final var info = client.consumerManagement(STREAM).consumer(consumer).await().atMost(TIMEOUT);
            assertThat(info.pending()).isZero();
            assertThat(info.acknowledgePending()).isZero();
        });
    }
}
