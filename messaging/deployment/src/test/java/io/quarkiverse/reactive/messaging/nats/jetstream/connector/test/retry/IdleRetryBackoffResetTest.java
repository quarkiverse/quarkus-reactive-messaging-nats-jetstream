package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.retry;

import static org.awaitility.Awaitility.await;

import java.time.Duration;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.nats.client.api.ConsumerConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.TestSpanExporter;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * An Incoming channel without traffic that has recovered from an outage resumes promptly after the next one: once its
 * subscription is bound and a pull completed, even without messages, its retry backoff starts again from
 * {@code retry-backoff}. Here an outage is the channel's consumer being deleted for a while.
 */
public class IdleRetryBackoffResetTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, ReceivingBean.class, Readiness.class))
            .withConfigurationResource("application-retry.properties")
            .overrideConfigKey("mp.messaging.incoming.retry.retry-backoff", "500")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @Inject
    ReceivingBean bean;

    @Test
    void resumesPromptlyAfterTwoOutagesWithoutTrafficInBetween() throws Exception {
        Readiness.awaitReady("retry");

        // an outage grows the backoff to many times retry-backoff (0.5, 1, 2, 4, 8 seconds, then 16)
        outage(Duration.ofSeconds(10));
        Readiness.awaitReady("retry");
        // no traffic: a few pulls complete without messages (timeout 1 second)
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(4)).until(() -> true);

        // a second, short outage: the channel retries after about retry-backoff again, not after 16 seconds
        outage(Duration.ofSeconds(2));
        client.publish(Message.of("after-second-outage"), "retry-test", "retry").await().atMost(Duration.ofSeconds(5));
        await().atMost(Duration.ofSeconds(8)).until(() -> bean.received().contains("after-second-outage"));
    }

    private void outage(Duration duration) throws Exception {
        final var jsm = client.nativeConnection().jetStreamManagement();
        jsm.deleteConsumer("retry-test", "retry-consumer");
        await().pollDelay(duration).atMost(duration.plusSeconds(1)).until(() -> true);
        jsm.addOrUpdateConsumer("retry-test", ConsumerConfiguration.builder()
                .durable("retry-consumer")
                .filterSubject("retry")
                .build());
    }
}
