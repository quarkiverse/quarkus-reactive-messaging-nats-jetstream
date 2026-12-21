package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.spi.Connector;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.JetStreamConnector;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.MessageConsumer;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.TestSpanExporter;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.reactive.messaging.health.HealthReport;

/**
 * The connection of the client may be closed on shutdown before the processor beans are destroyed, so the incoming
 * channels are stopped as soon as the application starts shutting down: a stopped channel takes the end of its
 * subscription as expected instead of reporting it as an error. Outgoing channels keep running, so the application can
 * still publish while shutting down.
 */
public class ShutdownStopsIncomingChannelsTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, Data.class, DataResource.class, DataConsumingBean.class,
                            DataCollectorBean.class, MessageConsumer.class))
            .withConfigurationResource("application-health.properties");

    @Inject
    @Connector(JetStreamConnector.CONNECTOR_NAME)
    JetStreamConnector connector;

    @Inject
    Client client;

    @Inject
    Event<ShutdownEvent> shutdown;

    @Test
    void shutdownStopsIncomingChannelsOnly() throws Exception {
        await().atMost(Duration.ofSeconds(30)).until(() -> connector.getReadiness().isOk());

        shutdown.fire(new ShutdownEvent());
        client.nativeConnection().close();

        // only a channel that is not stopped reports the closed connection as a liveness failure
        final var liveness = channels(connector.getLiveness());
        assertThat(liveness).containsEntry("data-consumer", true)
                .containsEntry("data-collector", true)
                .containsEntry("data", false)
                .containsEntry("data-emitter", false);
    }

    private static Map<String, Boolean> channels(HealthReport report) {
        return report.getChannels().stream()
                .collect(Collectors.toMap(HealthReport.ChannelInfo::getChannel, HealthReport.ChannelInfo::isOk));
    }
}
