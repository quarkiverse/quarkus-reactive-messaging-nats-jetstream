package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.datasource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.api.Stream;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.common.annotation.Identifier;

/**
 * A named datasource ({@code quarkus.messaging.nats.data-sources.secondary.*}) gets its own {@link Client} bean,
 * creates its own stream and consumer, and channels bound to it with {@code datasource=secondary} use it.
 */
class NamedDatasourceTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(NamedDatasourceBean.class, Readiness.class))
            .withConfigurationResource("application-named-datasource.properties");

    @Inject
    Client defaultClient;

    @Inject
    @Identifier("secondary")
    Client secondaryClient;

    @Inject
    ClientConfiguration configuration;

    @Inject
    NamedDatasourceBean bean;

    @BeforeEach
    void awaitReady() {
        Readiness.awaitReady();
    }

    @Test
    void namedDatasourceHasItsOwnClient() {
        assertThat(secondaryClient).isNotSameAs(defaultClient);
        assertThat(configuration.streams()).doesNotContainKey("named");
        assertThat(configuration.namedDatasource()).containsKey("secondary");
    }

    @Test
    void streamAndConsumerAreCreatedOnTheNamedDatasource() {
        final var stream = secondaryClient.streamManagement().stream("named").await().atMost(TIMEOUT);
        assertThat(stream).extracting(Stream::configuration).satisfies(configuration -> {
            assertThat(configuration.name()).isEqualTo("named");
            assertThat(configuration.subjects()).containsExactly("named-data");
        });

        final var consumer = secondaryClient.consumerManagement("named").consumer("named-consumer").await()
                .atMost(TIMEOUT);
        assertThat(consumer).isNotNull();
    }

    @Test
    void channelsBoundToTheNamedDatasourceExchangeMessages() throws Exception {
        // both datasources connect to the same server: close the default client so that the message only gets
        // through if both channels use the named datasource's client
        defaultClient.close();

        bean.send("hello secondary");

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(bean.received()).contains("hello secondary"));
    }
}
