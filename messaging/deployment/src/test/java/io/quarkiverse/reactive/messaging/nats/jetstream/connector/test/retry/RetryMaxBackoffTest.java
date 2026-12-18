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
 * However long an outage lasts, an Incoming channel never waits longer than {@code retry-max-backoff} before
 * retrying, so it resumes promptly once NATS is back.
 */
public class RetryMaxBackoffTest {
    private static final RestartableNatsServer nats = RestartableNatsServer.shared("retry-cap");

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, ReceivingBean.class, Retry.class, RestartableNatsServer.class))
            .withConfigurationResource("application-retry.properties")
            .overrideConfigKey("quarkus.messaging.nats.connection.servers", nats.url())
            .overrideConfigKey("mp.messaging.incoming.retry.retry-backoff", "1000")
            .overrideConfigKey("mp.messaging.incoming.retry.retry-max-backoff", "2000")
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
    void resumesWithinTheMaximumBackoffAfterALongOutage() {
        final var retry = new Retry(client, bean, nats);
        retry.awaitReceived("before", Duration.ofSeconds(30));

        // without a cap, a minute of failures would grow the backoff to well over half a minute
        retry.outage(Duration.ofSeconds(60));
        retry.awaitReceived("after-outage", Duration.ofSeconds(12));
    }
}
