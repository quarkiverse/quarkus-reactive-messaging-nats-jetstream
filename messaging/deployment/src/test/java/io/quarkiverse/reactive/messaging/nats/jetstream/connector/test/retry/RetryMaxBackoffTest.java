package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.retry;

import java.time.Duration;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.TestSpanExporter;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * However long an outage lasts, an Incoming channel never waits longer than {@code retry-max-backoff} before
 * retrying, so it resumes promptly once the outage is over. Here an outage is the channel's consumer being deleted
 * for a while.
 */
public class RetryMaxBackoffTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, ReceivingBean.class, Retry.class, Readiness.class))
            .withConfigurationResource("application-retry.properties")
            .overrideConfigKey("mp.messaging.incoming.retry.retry-backoff", "500")
            .overrideConfigKey("mp.messaging.incoming.retry.retry-max-backoff", "2000")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @Inject
    ReceivingBean bean;

    @Test
    void resumesWithinTheMaximumBackoffAfterALongOutage() throws Exception {
        final var retry = new Retry(client, bean);
        Readiness.awaitReady("retry");
        retry.awaitReceived("before", Duration.ofSeconds(10));

        // without the cap, 20 seconds of failures would grow the backoff to 16 seconds (0.5, 1, 2, 4, 8, then 16),
        // leaving the channel waiting about 10 seconds after the outage; capped, it retries every 2 seconds
        retry.outage(Duration.ofSeconds(20));
        retry.awaitReceived("after-outage", Duration.ofSeconds(5));
    }
}
