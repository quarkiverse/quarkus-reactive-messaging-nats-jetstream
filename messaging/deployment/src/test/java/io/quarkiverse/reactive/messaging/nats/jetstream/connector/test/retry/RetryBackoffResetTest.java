package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.retry;

import java.time.Duration;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.TestSpanExporter;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.health.RestartableNatsServer;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * An Incoming channel that has recovered from a long outage resumes promptly after the next short one: its retry
 * backoff starts again from {@code retry-backoff} instead of growing on from where the long outage left it.
 */
public class RetryBackoffResetTest {
    private static final RestartableNatsServer nats = RestartableNatsServer.shared("retry-reset");

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, ReceivingBean.class, Retry.class, RestartableNatsServer.class))
            .withConfigurationResource("application-retry.properties")
            .overrideConfigKey("quarkus.messaging.nats.connection.servers", nats.url())
            .overrideConfigKey("mp.messaging.incoming.retry.retry-backoff", "1000")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @Inject
    ReceivingBean bean;

    @AfterAll
    static void stopNats() {
        nats.remove();
    }

    @Test
    void resumesPromptlyAfterAShortOutageFollowingALongOne() {
        final var retry = new Retry(client, bean, nats);
        retry.awaitReceived("before", Duration.ofSeconds(30));

        // a long outage grows the backoff to many times retry-backoff
        retry.outage(Duration.ofSeconds(30));
        retry.awaitReceived("after-long-outage", Duration.ofSeconds(90));

        // after a short outage the channel retries after about retry-backoff again
        retry.outage(Duration.ofSeconds(3));
        retry.awaitReceived("after-short-outage", Duration.ofSeconds(10));
    }
}
