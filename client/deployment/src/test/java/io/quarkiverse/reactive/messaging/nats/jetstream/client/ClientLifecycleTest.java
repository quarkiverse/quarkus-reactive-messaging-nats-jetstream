package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.nats.client.JetStreamOptions;
import io.nats.client.KeyValueOptions;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ConnectionConfigurationMapper;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.AcknowledgeMetadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.quarkus.test.QuarkusExtensionTest;
import io.smallrye.common.vertx.VertxContext;
import io.vertx.core.internal.ContextInternal;
import io.vertx.mutiny.core.Vertx;

/**
 * The lifecycle of a {@link Client} created through {@link ClientFactory} against the Dev Services broker: the context
 * it delivers results on, how it shuts down, what it logs about its connection, and the options its native connection
 * honours.
 */
public class ClientLifecycleTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String STREAM = "lifecycle";

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class).addClass(LogCapture.class))
            .overrideConfigKey("quarkus.messaging.nats.streams.lifecycle.name", STREAM)
            .overrideConfigKey("quarkus.messaging.nats.streams.lifecycle.subjects", "lifecycle.>")
            .overrideConfigKey("quarkus.messaging.nats.streams.lifecycle.storage-type", "memory")
            .overrideConfigKey("quarkus.messaging.nats.consumers.lifecycle-reader.stream", STREAM)
            .overrideConfigKey("quarkus.messaging.nats.consumers.lifecycle-reader.filter-subject", "lifecycle.ack")
            .overrideConfigKey("quarkus.messaging.nats.consumers.lifecycle-reader.durable", "true")
            .overrideConfigKey(
                    "quarkus.log.category.\"io.quarkiverse.reactive.messaging.nats.jetstream.client.connection\".level",
                    "DEBUG");

    private static final LogCapture LOGS = LogCapture.of("io.quarkiverse.reactive.messaging.nats.jetstream.client.connection");

    @Inject
    Client client;

    @Inject
    Vertx vertx;

    @Inject
    TracerFactory tracerFactory;

    @Inject
    Serializer serializer;

    @Inject
    ClientConfiguration clientConfiguration;

    @Inject
    ConnectionConfigurationMapper connectionConfigurationMapper;

    @Test
    void resultsAreNotDeliveredOnTheContextOfTheRequestThatCreatedTheClient() throws Exception {
        final var requestContext = VertxContext.createNewDuplicatedContext(vertx.getDelegate().getOrCreateContext());
        ((ContextInternal) requestContext).localContextData().put("request", "first-request");
        final var created = new CompletableFuture<Client>();
        requestContext.runOnContext(ignored -> {
            try {
                created.complete(createClient());
            } catch (Throwable failure) {
                created.completeExceptionally(failure);
            }
        });

        try (var lazyClient = created.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
            final var local = lazyClient.streamManagement().stream(STREAM)
                    .map(ignored -> Optional.ofNullable(io.vertx.core.Vertx.currentContext())
                            .map(context -> ((ContextInternal) context).localContextData().get("request")))
                    .await().atMost(TIMEOUT);
            assertThat(local).isEmpty();
        }
    }

    @Test
    void closeDrainsInFlightPublishes() throws Exception {
        final var count = 200;
        final var nacked = new AtomicInteger();
        final var results = new ArrayList<CompletableFuture<Message<String>>>();
        final var closingClient = createClient();
        final var before = lastSequence();
        for (int i = 0; i < count; i++) {
            final var message = Message.of("drain-" + i, Metadata.of(),
                    metadata -> CompletableFuture.completedFuture(null),
                    (reason, metadata) -> {
                        nacked.incrementAndGet();
                        return CompletableFuture.completedFuture(null);
                    });
            results.add(closingClient.publish(message, STREAM, "lifecycle.drain").subscribeAsCompletionStage());
        }

        closingClient.close();

        CompletableFuture.allOf(results.toArray(CompletableFuture[]::new)).get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(nacked).hasValue(0);
        assertThat(results).allSatisfy(result -> assertThat(result.join().getMetadata(AcknowledgeMetadata.class)).isPresent());
        assertThat(lastSequence() - before).isEqualTo(count);
    }

    @Test
    void messagesTakenBeforeCloseCanBeAcknowledgedWhileClosing() throws Exception {
        client.publish(Message.of("held"), STREAM, "lifecycle.ack").await().atMost(TIMEOUT);
        final var closingClient = createClient();
        final var held = closingClient.<String> fetch(STREAM, "lifecycle-reader", Duration.ofSeconds(1), 1, String.class)
                .collect().first().await().atMost(TIMEOUT);
        assertThat(held.getPayload()).isEqualTo("held");
        // A fetch still waiting for messages keeps work in flight while the client closes
        final var waiting = closingClient.<String> fetch(STREAM, "lifecycle-reader", Duration.ofSeconds(3), 1, String.class)
                .collect().asList().subscribeAsCompletionStage();
        Thread.sleep(200);

        final var closed = CompletableFuture.runAsync(() -> {
            try {
                closingClient.close();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(500);
        assertThat(closed).isNotDone();

        held.ack().toCompletableFuture().get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        closed.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(waiting.toCompletableFuture().get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isEmpty();
        final var reader = client.consumerManagement(STREAM).consumer("lifecycle-reader").await().atMost(TIMEOUT);
        assertThat(reader.acknowledgePending()).isZero();
        assertThat(reader.ackFloor().streamSequence()).isEqualTo(reader.delivered().streamSequence());
    }

    @Test
    void eachConnectionEventIsLoggedOnce() throws Exception {
        final var connectedBefore = count("Connected to NATS server");
        final var closedBefore = count("Connection closed");

        createClient().close();

        Awaitility.await().atMost(TIMEOUT).until(() -> count("Connection closed") > closedBefore);
        Thread.sleep(500);
        assertThat(count("Connected to NATS server") - connectedBefore).isEqualTo(1);
        assertThat(count("Connection closed") - closedBefore).isEqualTo(1);
    }

    private long count(String prefix) {
        return messages(Level.FINE).stream().filter(message -> message.startsWith(prefix)).count();
    }

    @Test
    void connectionErrorsAreLoggedAtWarnLevel() throws Exception {
        final var connection = client.nativeConnection();
        final var dispatcher = connection.createDispatcher(message -> {
            throw new IllegalStateException("handler failure for warn level");
        });
        dispatcher.subscribe("lifecycle-core.warn");
        try {
            connection.publish("lifecycle-core.warn", "boom".getBytes(StandardCharsets.UTF_8));

            Awaitility.await().atMost(TIMEOUT).untilAsserted(() -> assertThat(messages(Level.WARNING))
                    .anyMatch(message -> message.contains("handler failure for warn level")));
        } finally {
            connection.closeDispatcher(dispatcher);
        }
    }

    @Test
    void nativeConnectionHonoursJetStreamOptions() throws Exception {
        final var options = JetStreamOptions.builder().prefix("no-such-api").requestTimeout(Duration.ofMillis(500))
                .build();

        final var management = client.nativeConnection().jetStreamManagement(options);

        assertThatThrownBy(management::getStreamNames).isInstanceOf(Exception.class);
        assertThat(client.nativeConnection().jetStreamManagement().getStreamNames()).contains(STREAM);
    }

    @Test
    void nativeConnectionHonoursKeyValueOptions() throws Exception {
        final var options = KeyValueOptions.builder().jsPrefix("no-such-api").jsRequestTimeout(Duration.ofMillis(500))
                .build();

        final var management = client.nativeConnection().keyValueManagement(options);

        assertThatThrownBy(management::getBucketNames).isInstanceOf(Exception.class);
        assertThat(client.nativeConnection().keyValueManagement().getBucketNames()).isNotNull();
    }

    private long lastSequence() {
        return client.streamManagement().stream(STREAM).await().atMost(TIMEOUT).streamState().lastSequence();
    }

    private List<String> messages(Level level) {
        return LOGS.messages(level);
    }

    private Client createClient() {
        final var configuration = connectionConfigurationMapper.map(clientConfiguration.connection());
        return new VertxClientFactory(vertx, tracerFactory).create(configuration, clientConfiguration.threadPool(),
                serializer);
    }
}
