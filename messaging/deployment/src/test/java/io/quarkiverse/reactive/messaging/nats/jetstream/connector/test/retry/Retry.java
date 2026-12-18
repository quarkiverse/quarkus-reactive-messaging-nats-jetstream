package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.retry;

import static org.awaitility.Awaitility.await;

import java.time.Duration;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.health.RestartableNatsServer;

/**
 * Drives the retry tests: takes NATS down for a while and checks how soon the Incoming channel receives again.
 */
record Retry(Client client, ReceivingBean bean, RestartableNatsServer nats) {

    void outage(Duration duration) {
        nats.stopServer();
        await().pollDelay(duration).atMost(duration.plusSeconds(1)).until(() -> true);
        nats.startServer();
    }

    /**
     * Publishes the payload as soon as the client has reconnected, then waits at most the given time for the
     * Incoming channel to receive it.
     */
    void awaitReceived(String payload, Duration within) {
        await().atMost(Duration.ofSeconds(60)).ignoreExceptions().until(() -> {
            client.publish(Message.of(payload), "retry-test", "retry").await().atMost(Duration.ofSeconds(2));
            return true;
        });
        await().atMost(within).until(() -> bean.received().contains(payload));
    }
}
