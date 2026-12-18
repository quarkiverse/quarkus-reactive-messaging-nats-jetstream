package io.quarkiverse.reactive.messaging.nats.jetstream.client.message;

import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import io.nats.client.JetStreamOptions;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Context;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.configuration.ConsumerConfiguration;

record MessageImpl<T>(@Nullable T getPayload,
        @NonNull Metadata getMetadata,
        @NonNull Function<Metadata, CompletionStage<Void>> getAckWithMetadata,
        @NonNull BiFunction<Throwable, Metadata, CompletionStage<Void>> getNackWithMetadata,
        @NonNull Function<Metadata, CompletionStage<Void>> getInProgressWithMetadata) implements Message<T> {
    /**
     * How long a synchronous acknowledgement waits for the server to confirm it: the default JetStream request
     * timeout.
     */
    static final Duration ACK_TIMEOUT = JetStreamOptions.DEFAULT_TIMEOUT;
    static final Function<Metadata, CompletionStage<Void>> NO_ACK = metadata -> Message.completed();
    static final BiFunction<Throwable, Metadata, CompletionStage<Void>> NO_NACK = (reason, metadata) -> Message
            .completed();

    static @NonNull Message<byte[]> received(final @NonNull NativeMessage message,
            final @NonNull Context context,
            final @NonNull ConsumerConfiguration consumerConfiguration) {
        final Function<Metadata, CompletionStage<Void>> ack = m -> {
            if (m.get(AcknowledgeMode.class).orElse(AcknowledgeMode.SYNC) == AcknowledgeMode.ASYNC) {
                return context.runOnContext(m).apply(() -> {
                    message.ack();
                    return null;
                });
            }
            return context.runBlocking(m).apply(() -> {
                try {
                    message.ackSync(ACK_TIMEOUT);
                    return null;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        };
        final BiFunction<Throwable, Metadata, CompletionStage<Void>> nack = (throwable, m) -> context.runOnContext(m)
                .apply(() -> {
                    try {
                        final var notAcknowledge = m.get(NotAcknowledgeMetadata.class);
                        final var withDelay = notAcknowledge.flatMap(NotAcknowledgeMetadata::withDelay);
                        if (notAcknowledge.map(NotAcknowledgeMetadata::terminates).orElse(false)) {
                            message.term();
                        } else if (withDelay.isPresent()) {
                            message.nakWithDelay(withDelay.get());
                        } else {
                            message.nak();
                        }
                        return null;
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
        final Function<Metadata, CompletionStage<Void>> inProgress = m -> context.runOnContext(m).apply(() -> {
            message.inProgress();
            return null;
        });
        final var metadata = ContextMetadata.capture(Metadata.of(consumerConfiguration,
                MessageMetadata.of(message.metaData()), MessageHeaders.of(message)));
        return new MessageImpl<>(message.getData(), metadata, ack, nack, inProgress);
    }
}
