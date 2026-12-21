package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.eclipse.microprofile.reactive.messaging.Message;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import io.nats.client.Connection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.StreamManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.api.Stream;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.PublisherChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply.CorrelationIdHandler;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply.ReplyFailureHandler;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.subscription.MultiEmitter;
import io.smallrye.mutiny.unchecked.Unchecked;

class MessageSubscriberProcessorTest {
    private final AtomicReference<Connection.Status> status = new AtomicReference<>(Connection.Status.CONNECTED);

    @Test
    void isNotHealthyUntilStreamExists() {
        final var subjects = new AtomicReference<Set<String>>(null);
        final var processor = processor(subjects, new AtomicInteger());
        final var emitter = subscribe(processor);

        try {
            emitter.emit(Message.of("published before the stream is verified"));
            assertThat(processor.health().healthy()).isFalse();

            subjects.set(Set.of("data.>"));

            await().atMost(Duration.ofSeconds(5)).until(() -> processor.health().healthy());
        } finally {
            processor.stop();
        }
    }

    @Test
    void isNotHealthyWhenSubjectIsNotOnStream() {
        final var lookups = new AtomicInteger();
        final var processor = processor(new AtomicReference<>(Set.of("other")), lookups);
        final var emitter = subscribe(processor);

        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> lookups.get() > 1);
            emitter.emit(Message.of("published to a subject that is not on the stream"));

            assertThat(processor.health().healthy()).isFalse();
            assertThat(processor.health().message()).contains("Subject data.test not found on stream test");
        } finally {
            processor.stop();
        }
    }

    @Test
    void isHealthyWhenWildcardSubjectIsCoveredByStreamSubject() {
        final var processor = processor(new AtomicReference<>(Set.of("account.*.orders.>")), new AtomicInteger(),
                "account.*.orders.>");
        subscribe(processor);

        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> processor.health().healthy());
        } finally {
            processor.stop();
        }
    }

    @Test
    void isNotHealthyWhenWildcardSubjectIsWiderThanStreamSubjects() {
        final var lookups = new AtomicInteger();
        final var processor = processor(new AtomicReference<>(Set.of("account.*.orders.>")), lookups, "account.>");
        final var emitter = subscribe(processor);

        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> lookups.get() > 1);
            emitter.emit(Message.of("published to subjects the stream does not store"));

            assertThat(processor.health().healthy()).isFalse();
            assertThat(processor.health().message())
                    .contains("Subject account.> not found on stream test");
        } finally {
            processor.stop();
        }
    }

    @Test
    void stopCancelsVerification() {
        final var lookups = new AtomicInteger();
        final var processor = processor(new AtomicReference<>(null), lookups);
        subscribe(processor);

        await().atMost(Duration.ofSeconds(5)).until(() -> lookups.get() > 1);
        processor.stop();
        final var lookupsAfterStop = lookups.get();

        // at most one in-flight lookup may still complete; no further retries for the whole period
        await().during(Duration.ofMillis(200)).atMost(Duration.ofSeconds(1))
                .until(() -> lookups.get() <= lookupsAfterStop + 1);
        assertThat(processor.health().healthy()).isFalse();
    }

    /**
     * {@code Client.publish} nacks a message it fails to publish and fails its Uni. The channel must keep publishing
     * subsequent messages.
     */
    @Test
    void publishesMessagesAfterPublishFailure() {
        final var published = new CopyOnWriteArrayList<String>();
        final var failures = new AtomicInteger();
        final var processor = processor(new AtomicReference<>(Set.of("data.>")), new AtomicInteger(),
                message -> {
                    if (Objects.equals(message.getPayload(), "fails")) {
                        failures.incrementAndGet();
                        return Uni.createFrom().failure(new IllegalStateException("publish failed"));
                    }
                    published.add(message.getPayload());
                    return Uni.createFrom().item(message);
                });
        final var emitter = subscribe(processor);

        try {
            emitter.emit(Message.of("fails"));
            await().atMost(Duration.ofSeconds(5)).until(() -> failures.get() == 1);
            emitter.emit(Message.of("after failure"));

            await().atMost(Duration.ofSeconds(5)).until(() -> published.contains("after failure"));
        } finally {
            processor.stop();
        }
    }

    /**
     * After a failed publish the channel must become ready again without further traffic, because a channel that is
     * not ready receives no traffic and would otherwise never recover.
     */
    @Test
    void recoversReadinessAfterPublishFailureWithoutTraffic() {
        final var subjects = new AtomicReference<Set<String>>(Set.of("data.>"));
        final var processor = processor(subjects, new AtomicInteger(),
                message -> Uni.createFrom().failure(new IllegalStateException("publish failed")));
        final var emitter = subscribe(processor);

        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> processor.readiness().healthy());
            subjects.set(null);
            emitter.emit(Message.of("fails"));
            await().atMost(Duration.ofSeconds(5)).until(() -> !processor.readiness().healthy());

            subjects.set(Set.of("data.>"));

            await().atMost(Duration.ofSeconds(5)).until(() -> processor.readiness().healthy());
        } finally {
            processor.stop();
        }
    }

    @Test
    void isNotReadyButAliveWhileReconnecting() {
        final var processor = processor(new AtomicReference<>(Set.of("data.>")), new AtomicInteger());
        subscribe(processor);

        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> processor.readiness().healthy());

            for (final var reconnecting : new Connection.Status[] { Connection.Status.DISCONNECTED,
                    Connection.Status.RECONNECTING, Connection.Status.CONNECTING }) {
                status.set(reconnecting);
                assertThat(processor.readiness().healthy()).isFalse();
                assertThat(processor.readiness().message()).contains(reconnecting.name());
                assertThat(processor.liveness().healthy()).isTrue();
            }

            status.set(Connection.Status.CONNECTED);
            assertThat(processor.readiness().healthy()).isTrue();
        } finally {
            processor.stop();
        }
    }

    @Test
    void isNotAliveWhenConnectionIsClosed() {
        final var processor = processor(new AtomicReference<>(Set.of("data.>")), new AtomicInteger());
        subscribe(processor);

        try {
            status.set(Connection.Status.CLOSED);

            assertThat(processor.readiness().healthy()).isFalse();
            assertThat(processor.liveness().healthy()).isFalse();
        } finally {
            processor.stop();
        }
    }

    @Test
    void isAliveWhenConnectionIsClosedAfterStop() {
        final var processor = processor(new AtomicReference<>(Set.of("data.>")), new AtomicInteger());
        subscribe(processor);

        processor.stop();
        status.set(Connection.Status.CLOSED);

        assertThat(processor.liveness().healthy()).isTrue();
    }

    /**
     * Once {@code stop()} has been called, a message emitted afterwards must not initiate a new publish. This guards
     * against the shutdown case where the upstream is still active and delivers a late message after the processor has
     * been asked to cease operations.
     */
    @Test
    void doesNotPublishMessagesEmittedAfterStop() {
        final var published = new CopyOnWriteArrayList<String>();
        final var processor = processor(new AtomicReference<>(Set.of("data.>")), new AtomicInteger(),
                message -> {
                    published.add(message.getPayload());
                    return Uni.createFrom().item(message);
                });
        final var source = new AtomicReference<MultiEmitter<? super Message<String>>>();

        Multi.createFrom().<Message<String>> emitter(source::set).subscribe(processor.subscriber());
        try {
            source.get().emit(Message.of("before"));
            await().atMost(Duration.ofSeconds(5)).until(() -> published.contains("before"));

            processor.stop();
            final var nack = new CompletableFuture<Throwable>();
            source.get().emit(Message.of("after").withNack(reason -> {
                nack.complete(reason);
                return CompletableFuture.completedFuture(null);
            }));

            // The guard is evaluated when the message is processed, so a late publish cannot occur.
            assertThat(published).containsExactly("before");
            // The message is not acknowledged, so its sender is not left waiting
            assertThat(nack).succeedsWithin(Duration.ofSeconds(5)).isInstanceOf(IllegalStateException.class);
        } finally {
            source.get().complete();
            processor.stop();
        }
    }

    @Test
    void publishesOneMessageAfterAnotherByDefault() {
        final var publishes = new CopyOnWriteArrayList<CompletableFuture<Void>>();
        final var started = new CopyOnWriteArrayList<String>();
        final var processor = processor(new AtomicReference<>(Set.of("data.>")), new AtomicInteger(), "data.test", 1,
                message -> {
                    final var publish = new CompletableFuture<Void>();
                    publishes.add(publish);
                    started.add(message.getPayload());
                    return Uni.createFrom().completionStage(publish).replaceWith(message);
                });
        final var emitter = subscribe(processor);

        try {
            emitter.emit(Message.of("first"));
            emitter.emit(Message.of("second"));
            await().atMost(Duration.ofSeconds(5)).until(() -> started.size() == 1);
            await().during(Duration.ofMillis(200)).atMost(Duration.ofSeconds(1)).until(() -> started.size() == 1);

            publishes.getFirst().complete(null);

            await().atMost(Duration.ofSeconds(5)).until(() -> started.size() == 2);
            assertThat(started).containsExactly("first", "second");
        } finally {
            processor.stop();
        }
    }

    @Test
    void publishesConcurrentlyUpToMaxInflight() {
        final var started = new CopyOnWriteArrayList<String>();
        final var processor = processor(new AtomicReference<>(Set.of("data.>")), new AtomicInteger(), "data.test", 2,
                message -> {
                    started.add(message.getPayload());
                    return Uni.createFrom().nothing();
                });
        final var emitter = subscribe(processor);

        try {
            emitter.emit(Message.of("first"));
            emitter.emit(Message.of("second"));
            emitter.emit(Message.of("third"));

            await().atMost(Duration.ofSeconds(5)).until(() -> started.size() == 2);
            await().during(Duration.ofMillis(200)).atMost(Duration.ofSeconds(1)).until(() -> started.size() == 2);
        } finally {
            processor.stop();
        }
    }

    private MultiEmitter<? super Message<String>> subscribe(MessageSubscriberProcessor<String> processor) {
        final var emitter = new AtomicReference<MultiEmitter<? super Message<String>>>();
        Multi.createFrom().<Message<String>> emitter(emitter::set).subscribe(processor.subscriber());
        return emitter.get();
    }

    /**
     * @param subjects the subjects of the stream, or {@code null} while the stream does not exist
     * @param lookups counts the stream lookups made by the processor
     */
    private MessageSubscriberProcessor<String> processor(AtomicReference<Set<String>> subjects, AtomicInteger lookups) {
        return processor(subjects, lookups, message -> Uni.createFrom().item(message));
    }

    private MessageSubscriberProcessor<String> processor(AtomicReference<Set<String>> subjects, AtomicInteger lookups,
            String subject) {
        return processor(subjects, lookups, subject, message -> Uni.createFrom().item(message));
    }

    private MessageSubscriberProcessor<String> processor(AtomicReference<Set<String>> subjects, AtomicInteger lookups,
            Function<io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<String>, Uni<io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<String>>> publish) {
        return processor(subjects, lookups, "data.test", publish);
    }

    private MessageSubscriberProcessor<String> processor(AtomicReference<Set<String>> subjects, AtomicInteger lookups,
            String subject,
            Function<io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<String>, Uni<io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<String>>> publish) {
        return processor(subjects, lookups, subject, 1, publish);
    }

    @SuppressWarnings({ "unchecked", "ReactiveStreamsUnusedPublisher" })
    private MessageSubscriberProcessor<String> processor(AtomicReference<Set<String>> subjects, AtomicInteger lookups,
            String subject, int maxInflight,
            Function<io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<String>, Uni<io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<String>>> publish) {
        final var streamManagement = (StreamManagement) Proxy.newProxyInstance(StreamManagement.class.getClassLoader(),
                new Class<?>[] { StreamManagement.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("stream")) {
                        return Uni.createFrom().item(Unchecked.supplier(() -> {
                            lookups.incrementAndGet();
                            final var current = subjects.get();
                            if (current == null) {
                                throw new IllegalStateException("stream not found");
                            }
                            return stream(current);
                        }));
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final var client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] { Client.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("streamManagement")) {
                        return streamManagement;
                    }
                    if (method.getName().equals("connectionStatus")) {
                        return status.get();
                    }
                    if (method.getName().equals("publish")) {
                        return publish.apply(
                                (io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<String>) args[0]);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return new MessageSubscriberProcessor<>(configuration(subject, maxInflight), client);
    }

    private static Stream stream(Set<String> subjects) {
        final var configuration = (StreamConfiguration) Proxy.newProxyInstance(
                StreamConfiguration.class.getClassLoader(), new Class<?>[] { StreamConfiguration.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("subjects")) {
                        return subjects;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return (Stream) Proxy.newProxyInstance(Stream.class.getClassLoader(), new Class<?>[] { Stream.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("configuration")) {
                        return configuration;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static PublisherChannelConfiguration configuration(String channelSubject, int maxInflight) {
        return new PublisherChannelConfiguration() {
            @Override
            public int maxInflight() {
                return maxInflight;
            }

            @Override
            public @NonNull String name() {
                return "test-out";
            }

            @Override
            public @NonNull String stream() {
                return "test";
            }

            @Override
            public @NonNull Optional<Duration> retryBackoff() {
                return Optional.of(Duration.ofMillis(10));
            }

            @Override
            public @NonNull Optional<String> datasource() {
                return Optional.empty();
            }

            @Override
            public @NonNull String subject() {
                return channelSubject;
            }

            @Override
            public @NonNull Optional<String> replySubject() {
                return Optional.empty();
            }

            @Override
            public @NonNull Optional<Duration> replyTimeout() {
                return Optional.empty();
            }

            @Override
            public @NonNull Optional<Duration> replyInactiveThreshold() {
                return Optional.empty();
            }

            @SuppressWarnings({ "DataFlowIssue" })
            @Override
            public @NonNull CorrelationIdHandler replyCorrelationIdHandler() {
                return null;
            }

            @Override
            public @NonNull Optional<ReplyFailureHandler> replyFailureHandler() {
                return Optional.empty();
            }
        };
    }

}
