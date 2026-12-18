package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.outgoing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.eclipse.microprofile.reactive.messaging.Message;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessageSubscriberProcessor;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.TestSpanExporter;
import io.quarkus.arc.Arc;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.common.annotation.Identifier;

/**
 * Stopping the channel is what application shutdown does: the channel's processor bean is destroyed.
 */
public class OutgoingChannelStopTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(TestSpanExporter.class, Readiness.class, OutgoingEmitters.class))
            .withConfigurationResource("application-outgoing.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @Inject
    OutgoingEmitters emitters;

    @Test
    void messageSentAfterStopIsNacked() throws Exception {
        Readiness.awaitReady("stopping");

        final var processor = Arc.container()
                .select(MessageSubscriberProcessor.class, Identifier.Literal.of("stopping")).getHandle();
        // A lazy handle only destroys the bean once it has resolved the instance
        processor.get();
        processor.destroy();

        final var nacked = new CompletableFuture<Throwable>();
        emitters.stopping().send(Message.of("late")
                .withAck(() -> {
                    nacked.completeExceptionally(new AssertionError("A message sent after stop was published"));
                    return CompletableFuture.completedFuture(null);
                })
                .withNack(failure -> {
                    nacked.complete(failure);
                    return CompletableFuture.completedFuture(null);
                }));

        assertThat(nacked.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isNotNull();
    }
}
