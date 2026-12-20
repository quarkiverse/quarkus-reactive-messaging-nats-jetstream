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
 * An Incoming channel that has recovered from a long outage resumes promptly after the next short one: its retry
 * backoff starts again from {@code retry-backoff} instead of growing on from where the long outage left it. Here an
 * outage is the channel's consumer being deleted for a while.
 */
public class RetryBackoffResetTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, ReceivingBean.class, Retry.class, Readiness.class))
            .withConfigurationResource("application-retry.properties")
            .overrideConfigKey("mp.messaging.incoming.retry.retry-backoff", "500")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @Inject
    ReceivingBean bean;

    @Test
    void resumesPromptlyAfterAShortOutageFollowingALongOne() throws Exception {
        final var retry = new Retry(client, bean);
        Readiness.awaitReady("retry");
        retry.awaitReceived("before", Duration.ofSeconds(10));

        // a long outage grows the backoff to many times retry-backoff (0.5, 1, 2, 4, 8 seconds, then 16)
        retry.outage(Duration.ofSeconds(10));
        retry.awaitReceived("after-long-outage", Duration.ofSeconds(20));

        // after a short outage the channel retries after about retry-backoff again (0.5, 1, 2 seconds), not after
        // 16 seconds or more
        retry.outage(Duration.ofSeconds(2));
        retry.awaitReceived("after-short-outage", Duration.ofSeconds(6));
    }
}
