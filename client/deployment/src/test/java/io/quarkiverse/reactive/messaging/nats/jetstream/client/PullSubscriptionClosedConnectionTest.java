package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.SubscriptionException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * A pull subscription fails once the connection is closed, so its subscriber can tell and retry, instead of pulling
 * from the closed connection forever. Closes the connection of the client, so it has a Quarkus application of its own.
 */
public class PullSubscriptionClosedConnectionTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(
                    () -> ShrinkWrap.create(JavaArchive.class).addClasses(Data.class, ClientConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties");

    @Inject
    Client client;

    @Test
    void subscriptionFailsWhenTheConnectionIsClosed() throws Exception {
        final var subject = "client-test.pull.closed-connection";
        client.consumerManagement("client-test")
                .addIfAbsent(new ClientConsumerConfiguration("closed-connection", Set.of(subject)))
                .await().atMost(TIMEOUT);
        final var received = new CopyOnWriteArrayList<Data>();
        final var failure = new AtomicReference<Throwable>();
        final var subscription = client.subscribe("client-test", "closed-connection", Duration.ofMillis(500), 10, Data.class)
                .subscribe().with(message -> {
                    received.add(message.getPayload());
                    message.ack();
                }, failure::set);
        try {
            client.publish(Message.of(new Data("before-close")), "client-test", subject).await().atMost(TIMEOUT);
            Awaitility.await().atMost(TIMEOUT).until(() -> received.contains(new Data("before-close")));

            client.nativeConnection().close();

            Awaitility.await().atMost(TIMEOUT).until(() -> failure.get() != null);
            assertThat(failure.get()).isInstanceOf(SubscriptionException.class);
        } finally {
            subscription.cancel();
        }
    }
}
