package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.logging.Level;

import jakarta.inject.Inject;

import org.jboss.logmanager.ExtLogRecord;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.common.annotation.Identifier;

/**
 * An {@link io.nats.client.ErrorListener} bean qualified with a datasource's identifier receives the errors of that
 * datasource's connection, and the unsupported {@code error-listener} setting only logs a deprecation warning.
 */
public class ErrorListenerBeanTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClass(RecordingErrorListener.class))
            .overrideConfigKey("quarkus.messaging.nats.connection.error-listener", "com.example.LegacyErrorListener")
            .setLogRecordPredicate(record -> record.getLoggerName().equals(ClientBeanCreator.class.getName()))
            .assertLogRecords(records -> assertThat(records)
                    .filteredOn(record -> record.getLevel().equals(Level.WARNING))
                    .map(record -> ((ExtLogRecord) record).getFormattedMessage())
                    .anyMatch(message -> message.contains("error-listener")
                            && message.contains("deprecated")
                            && message.contains("@Identifier(\"default\")")));

    @Inject
    Client client;

    @Inject
    @Identifier("default")
    RecordingErrorListener errorListener;

    @Test
    void errorListenerBeanOfTheDatasourceReceivesItsErrors() throws Exception {
        final var connection = client.nativeConnection();
        final var dispatcher = connection.createDispatcher(message -> {
            throw new IllegalStateException("handler failure for the listener bean");
        });
        dispatcher.subscribe("error-listener.core");
        try {
            connection.publish("error-listener.core", "boom".getBytes(StandardCharsets.UTF_8));

            Awaitility.await().atMost(TIMEOUT).untilAsserted(() -> assertThat(errorListener.exceptions())
                    .anyMatch(exception -> "handler failure for the listener bean".equals(exception.getMessage())));
        } finally {
            connection.closeDispatcher(dispatcher);
        }
    }
}
