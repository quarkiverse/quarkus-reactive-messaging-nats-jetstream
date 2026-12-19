package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.outgoing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * An outgoing channel keeps its upstream backpressured: a sender that emits far more messages than the channel
 * prefetches, as fast as it can, gets every message stored, in order, instead of failing the channel.
 */
public class OutgoingBurstTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class).addClasses(OutgoingBurst.class))
            .withConfigurationResource("application-outgoing-burst.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    OutgoingBurst burst;

    @Inject
    Client client;

    @Test
    void burstFromAStreamIsStoredInOrder() throws Exception {
        assertStoredInOrder("burst-stream");
    }

    @Test
    void burstFromAnEmitterIsStoredInOrder() throws Exception {
        IntStream.range(0, OutgoingBurst.SIZE).mapToObj(String::valueOf).forEach(burst.emitter()::send);

        assertStoredInOrder("burst-emitter");
    }

    private void assertStoredInOrder(String stream) throws Exception {
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(200)).until(
                () -> client.streamManagement().stream(stream).await().atMost(TIMEOUT).streamState()
                        .lastSequence() >= OutgoingBurst.SIZE);
        assertThat(stored(stream)).containsExactlyElementsOf(
                IntStream.range(0, OutgoingBurst.SIZE).mapToObj(String::valueOf).toList());
    }

    @SuppressWarnings("resource")
    private List<String> stored(String stream) throws Exception {
        final var jsm = client.nativeConnection().jetStreamManagement();
        final var stored = new ArrayList<String>();
        final var lastSequence = jsm.getStreamInfo(stream).getStreamState().getLastSequence();
        for (long sequence = 1; sequence <= lastSequence; sequence++) {
            stored.add(new String(jsm.getMessage(stream, sequence).getData(), StandardCharsets.UTF_8).replace("\"", ""));
        }
        return stored;
    }
}
