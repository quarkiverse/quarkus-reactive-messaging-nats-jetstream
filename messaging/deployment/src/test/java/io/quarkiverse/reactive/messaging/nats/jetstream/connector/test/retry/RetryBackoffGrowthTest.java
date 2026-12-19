package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.retry;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.nats.client.api.ConsumerConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * An Incoming channel whose consumer exists but whose subscription keeps failing (here: a pull subscription to a push
 * consumer that replaced the channel's pull consumer) backs off further with every attempt: finding the consumer does
 * not reset the backoff.
 */
public class RetryBackoffGrowthTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class).addClasses(RetryGrowthBean.class, Readiness.class))
            .withConfigurationResource("application-retry-growth.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    Client client;

    @SuppressWarnings("resource")
    @Test
    void backoffGrowsWhileTheSubscriptionKeepsFailing() throws Exception {
        Readiness.awaitReady("retry-growth");
        final var connection = client.nativeConnection();
        final var jsm = connection.jetStreamManagement();
        jsm.deleteConsumer("retry-growth", "retry-growth-consumer");
        jsm.addOrUpdateConsumer("retry-growth", ConsumerConfiguration.builder()
                .durable("retry-growth-consumer")
                .filterSubject("retry-growth")
                .deliverSubject("_retry_growth")
                .build());
        final var attempts = new AtomicInteger();
        final var dispatcher = connection.createDispatcher(message -> attempts.incrementAndGet());
        try {
            dispatcher.subscribe("$JS.API.CONSUMER.INFO.retry-growth.retry-growth-consumer");
            connection.flush(Duration.ofSeconds(10));
            Thread.sleep(2000);
            final var before = attempts.get();

            Thread.sleep(5000);

            // Retrying every 100 ms would look the consumer up dozens of times; doubling backoffs only a few times
            assertThat(attempts.get() - before).isLessThan(10);
        } finally {
            connection.closeDispatcher(dispatcher);
        }
    }
}
