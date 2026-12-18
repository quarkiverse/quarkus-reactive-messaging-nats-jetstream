package io.quarkiverse.reactive.messaging.nats.jetstream.connector.message;

import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.microprofile.reactive.messaging.Metadata;
import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.AcknowledgeMode;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.NotAcknowledgeMetadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.FailureStrategy;
import io.smallrye.reactive.messaging.providers.MetadataInjectableMessage;
import io.smallrye.reactive.messaging.providers.locals.ContextAwareMessage;

/**
 * A message received by the NATS client, as a Reactive Messaging message. It runs on the Vert.x context the client
 * gave it, and acknowledging it acknowledges the received message with the {@link AcknowledgeMode} of its channel.
 * Nacking it follows the channel's {@link FailureStrategy}, unless the nack metadata carries a
 * {@link NotAcknowledgeMetadata}.
 */
final class IncomingMessage<T> implements ContextAwareMessage<T>, MetadataInjectableMessage<T> {
    private final io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<T> message;
    private final AcknowledgeMode ackMode;
    private final FailureStrategy failureStrategy;
    private final Consumer<Throwable> failChannel;
    private volatile Metadata metadata;

    IncomingMessage(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.@NonNull Message<T> message,
            @NonNull Metadata metadata,
            @NonNull AcknowledgeMode ackMode,
            @NonNull FailureStrategy failureStrategy,
            @NonNull Consumer<Throwable> failChannel) {
        this.message = message;
        this.metadata = metadata;
        this.ackMode = ackMode;
        this.failureStrategy = failureStrategy;
        this.failChannel = failChannel;
    }

    @Override
    public T getPayload() {
        return message.getPayload();
    }

    @Override
    public Metadata getMetadata() {
        return metadata;
    }

    @Override
    public synchronized void injectMetadata(Object metadataObject) {
        this.metadata = metadata.with(metadataObject);
    }

    @Override
    public Function<Metadata, CompletionStage<Void>> getAckWithMetadata() {
        return metadata -> message.ack(Messages.toClient(metadata).with(ackMode));
    }

    @Override
    public BiFunction<Throwable, Metadata, CompletionStage<Void>> getNackWithMetadata() {
        return (reason, metadata) -> {
            final var clientMetadata = Messages.toClient(metadata);
            if (clientMetadata.get(NotAcknowledgeMetadata.class).isPresent()) {
                return message.nack(reason, clientMetadata);
            }
            return switch (failureStrategy) {
                case NAK -> message.nack(reason, clientMetadata);
                case TERM -> message.nack(reason, clientMetadata.with(NotAcknowledgeMetadata.terminate()));
                case FAIL -> message.nack(reason, clientMetadata)
                        .whenComplete((ignored, failure) -> failChannel.accept(reason));
            };
        };
    }
}
