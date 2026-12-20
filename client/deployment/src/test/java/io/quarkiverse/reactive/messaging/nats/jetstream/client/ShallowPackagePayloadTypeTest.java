package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.inject.Inject;

import org.ShallowPayload;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.PayloadTypeException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.SubscriptionException;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.mutiny.Uni;

/**
 * An application class in a single-segment package ({@code org}) allows only the application's classes of that
 * package as payload types, not every class under {@code org.*}.
 */
public class ShallowPackagePayloadTypeTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String STREAM = "client-test";
    private static final String TYPE_HEADER = io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Headers.MESSAGE_TYPE_HEADER;

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(ShallowPayload.class, ClientConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties");

    @Inject
    Client client;

    @Test
    void shallowPackageOfAnApplicationClassDoesNotAllowItsSubpackages() throws Exception {
        final var subject = "client-test.shallow-package." + UUID.randomUUID();
        final var consumer = "shallow-package-" + UUID.randomUUID();
        client.consumerManagement(STREAM).addIfAbsent(new ClientConsumerConfiguration(consumer, Set.of(subject)))
                .await().atMost(TIMEOUT);
        // a loadable library class under the application class's package
        publishRaw(subject, org.jboss.logging.Logger.class.getName(), "{}");
        publishRaw(subject, ShallowPayload.class.getName(), "{\"value\":\"application\"}");

        assertThatThrownBy(() -> client.next(STREAM, consumer, TIMEOUT).await().atMost(TIMEOUT))
                .isInstanceOf(SubscriptionException.class)
                .hasCauseInstanceOf(PayloadTypeException.class);
        final var received = client.<ShallowPayload> next(STREAM, consumer, TIMEOUT).await().atMost(TIMEOUT);

        assertThat(received.getPayload()).isEqualTo(new ShallowPayload("application"));
        Uni.createFrom().completionStage(received.ack()).await().atMost(TIMEOUT);
    }

    @SuppressWarnings("resource")
    private void publishRaw(String subject, String type, String payload) throws Exception {
        final var headers = new Headers();
        headers.put(TYPE_HEADER, List.of(type));
        client.nativeConnection().jetStream().publish(NatsMessage.builder()
                .subject(subject)
                .headers(headers)
                .data(payload.getBytes(StandardCharsets.UTF_8))
                .build());
    }
}
