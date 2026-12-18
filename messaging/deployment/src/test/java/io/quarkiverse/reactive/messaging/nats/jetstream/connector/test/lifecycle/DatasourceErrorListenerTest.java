package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import jakarta.inject.Inject;

import org.awaitility.Awaitility;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.common.annotation.Identifier;

/**
 * In an application with the messaging extension, an error listener bean qualified with a named datasource's
 * identifier receives the errors of that datasource's connection, and only those.
 */
public class DatasourceErrorListenerTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClass(SecondaryErrorListener.class))
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.secondary.connection.servers",
                    "${quarkus.messaging.nats.connection.servers}")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.secondary.connection.username",
                    "${quarkus.messaging.nats.connection.username}")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.secondary.connection.password",
                    "${quarkus.messaging.nats.connection.password}");

    @Inject
    Client defaultClient;

    @Inject
    @Identifier("secondary")
    Client secondaryClient;

    @Inject
    @Identifier("secondary")
    SecondaryErrorListener errorListener;

    @Test
    void errorListenerReceivesTheErrorsOfItsDatasourceOnly() throws Exception {
        failHandlerOn(defaultClient, "default handler failure");
        failHandlerOn(secondaryClient, "secondary handler failure");

        Awaitility.await().atMost(TIMEOUT).untilAsserted(() -> assertThat(errorListener.exceptions())
                .anyMatch(exception -> "secondary handler failure".equals(exception.getMessage())));
        assertThat(errorListener.exceptions())
                .noneMatch(exception -> "default handler failure".equals(exception.getMessage()));
    }

    private static void failHandlerOn(Client client, String failure) throws Exception {
        final var connection = client.nativeConnection();
        final var subject = "error-listener." + failure.split(" ")[0];
        final var dispatcher = connection.createDispatcher(message -> {
            throw new IllegalStateException(failure);
        });
        dispatcher.subscribe(subject);
        connection.publish(subject, "boom".getBytes(StandardCharsets.UTF_8));
        connection.flush(TIMEOUT);
    }
}
