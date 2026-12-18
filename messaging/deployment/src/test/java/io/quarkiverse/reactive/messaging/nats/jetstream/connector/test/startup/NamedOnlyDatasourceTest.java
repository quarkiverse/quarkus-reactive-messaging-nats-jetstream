package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.health.RestartableNatsServer;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * An application that configures only named datasources starts without a default connection.
 */
public class NamedOnlyDatasourceTest {
    private static final RestartableNatsServer nats = RestartableNatsServer.shared("named-only");

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(StringProducingBean.class, Collector.class, RestartableNatsServer.class))
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("quarkus.messaging.nats.devservices.enabled", "false")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.named.connection.servers", nats.url())
            .overrideConfigKey("quarkus.messaging.nats.data-sources.named.streams.named.name", "named")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.named.streams.named.subjects", "named")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.named.consumers.named.stream", "named")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.named.consumers.named.name", "named-consumer")
            .overrideConfigKey("quarkus.messaging.nats.data-sources.named.consumers.named.durable", "true")
            .overrideConfigKey("mp.messaging.outgoing.out.connector", "quarkus-jetstream")
            .overrideConfigKey("mp.messaging.outgoing.out.datasource", "named")
            .overrideConfigKey("mp.messaging.outgoing.out.stream", "named")
            .overrideConfigKey("mp.messaging.outgoing.out.subject", "named")
            .overrideConfigKey("mp.messaging.incoming.named-in.connector", "quarkus-jetstream")
            .overrideConfigKey("mp.messaging.incoming.named-in.datasource", "named")
            .overrideConfigKey("mp.messaging.incoming.named-in.stream", "named")
            .overrideConfigKey("mp.messaging.incoming.named-in.consumer", "named-consumer");

    @AfterAll
    static void stopNats() {
        nats.remove();
    }

    @Inject
    StringProducingBean producer;

    @Inject
    Collector collector;

    @Test
    void deliversThroughTheNamedDatasource() {
        producer.send("hello");

        await().atMost(Duration.ofSeconds(30)).until(() -> collector.received().contains("hello"));
        assertThat(collector.received()).containsExactly("hello");
    }

    @ApplicationScoped
    public static class Collector {
        private final List<String> received = new CopyOnWriteArrayList<>();

        @Incoming("named-in")
        public void consume(String content) {
            received.add(content);
        }

        List<String> received() {
            return received;
        }
    }
}
