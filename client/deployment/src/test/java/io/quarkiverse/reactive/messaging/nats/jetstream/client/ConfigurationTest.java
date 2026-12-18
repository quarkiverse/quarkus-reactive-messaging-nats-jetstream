package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.logging.Level;

import jakarta.inject.Inject;

import org.jboss.logmanager.ExtLogRecord;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.ConsumerLimits;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * Streams, consumers, key-value stores and object stores configured in {@code application.properties} are created on
 * the server exactly as configured. Every assertion reads the resource back from the server.
 */
public class ConfigurationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .withConfigurationResource("application-configuration.properties")
            .setLogRecordPredicate(record -> record.getLevel().intValue() >= Level.WARNING.intValue()
                    && record.getLoggerName() != null && record.getLoggerName().startsWith("io.quarkiverse"))
            .assertLogRecords(records -> assertThat(records)
                    .extracting(record -> record instanceof ExtLogRecord extLogRecord ? extLogRecord.getFormattedMessage()
                            : record.getMessage())
                    .anySatisfy(message -> assertThat(message).contains("settings").contains("sealed")
                            .contains("deprecated"))
                    .anySatisfy(message -> assertThat(message).contains("ephemeral-consumer").contains("durable"))
                    .noneSatisfy(message -> assertThat(message).contains("headers-consumer")));

    @Inject
    Client client;

    @Test
    void streamNameDefaultsToTheConfigurationKey() {
        assertThat(streamConfiguration("settings").name()).isEqualTo("settings");
    }

    @Test
    void streamNameOfANamedDatasourceDefaultsToTheConfigurationKey() {
        assertThat(streamConfiguration("named-settings").name()).isEqualTo("named-settings");
    }

    @Test
    void noAckDefaultsToFalse() {
        assertThat(streamConfiguration("settings").noAck()).isFalse();
    }

    @Test
    void noAckIsApplied() {
        assertThat(streamConfiguration("no-ack").noAck()).isTrue();
    }

    @Test
    void consumerLimitsNeedNoMaximumAcknowledgePending() {
        assertThat(streamConfiguration("settings").consumerLimits()).map(ConsumerLimits::inactiveThreshold)
                .contains(java.util.Optional.of(Duration.ofHours(1)));
    }

    @Test
    void republishNeedsNoHeadersOnly() {
        assertThat(streamConfiguration("settings").republish()).hasValueSatisfying(republish -> {
            assertThat(republish.source()).isEqualTo("settings.>");
            assertThat(republish.destination()).isEqualTo("republished.>");
            assertThat(republish.headersOnly()).isFalse();
        });
    }

    @Test
    void consumerNameDefaultsToTheConfigurationKeyAndHeadersOnlyIsApplied() {
        final var consumer = client.consumerManagement("settings").consumer("headers-consumer").await().atMost(TIMEOUT);

        assertThat(consumer.configuration().name()).isEqualTo("headers-consumer");
        assertThat(consumer.configuration().durable()).isTrue();
        assertThat(consumer.configuration().headersOnly()).isTrue();
    }

    @Test
    void keyValueBucketNameDefaultsToTheConfigurationKeyAndMaximumValueSizeIsApplied() {
        final var status = client.keyValue("kv-settings").status().await().atMost(TIMEOUT);

        assertThat(status.configuration().bucketName()).isEqualTo("kv-settings");
        assertThat(status.configuration().maximumValueSize()).contains(128);
    }

    @Test
    void objectStoreBucketNameDefaultsToTheConfigurationKey() {
        assertThat(client.objectStoreManagement().bucketNames().await().atMost(TIMEOUT)).contains("objects");
    }

    private StreamConfiguration streamConfiguration(String stream) {
        return client.streamManagement().stream(stream).await().atMost(TIMEOUT).configuration();
    }
}
