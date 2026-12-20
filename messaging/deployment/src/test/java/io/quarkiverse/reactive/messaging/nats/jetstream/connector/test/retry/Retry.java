package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.retry;

import static org.awaitility.Awaitility.await;

import java.time.Duration;

import io.nats.client.api.ConsumerConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;

/**
 * Drives the retry tests: deletes the consumer of the Incoming channel for a while and checks how soon the channel
 * receives again. Deleting the consumer fails the bound pull subscription and every retry until it is re-created,
 * unlike restarting NATS, which the client survives by reconnecting.
 */
record Retry(Client client, ReceivingBean bean) {

    void outage(Duration duration) throws Exception {
        final var jsm = client.nativeConnection().jetStreamManagement();
        jsm.deleteConsumer("retry-test", "retry-consumer");
        await().pollDelay(duration).atMost(duration.plusSeconds(1)).until(() -> true);
        jsm.addOrUpdateConsumer("retry-test", ConsumerConfiguration.builder()
                .durable("retry-consumer")
                .filterSubject("retry")
                .build());
    }

    /**
     * Publishes the payload, then waits at most the given time for the Incoming channel to receive it.
     */
    void awaitReceived(String payload, Duration within) {
        client.publish(Message.of(payload), "retry-test", "retry").await().atMost(Duration.ofSeconds(5));
        await().atMost(within).until(() -> bean.received().contains(payload));
    }
}
