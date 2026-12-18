package io.quarkiverse.reactive.messaging.nats.jetstream.connector.message;

import java.util.ArrayList;
import java.util.function.Consumer;

import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Metadata;
import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.AcknowledgeMode;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.ContextMetadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TraceContextMetadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.FailureStrategy;
import io.smallrye.reactive.messaging.TracingMetadata;
import io.smallrye.reactive.messaging.providers.locals.LocalContextMetadata;

/**
 * Converts between Reactive Messaging messages and the messages of the NATS client. Metadata items are carried over
 * as they are, except the Vert.x context ({@link LocalContextMetadata} and {@link ContextMetadata}) and the tracing
 * context ({@link TracingMetadata} and {@link TraceContextMetadata}), which are translated.
 */
public final class Messages {

    private Messages() {
    }

    /**
     * @param message a message received by the client; must not be null
     * @return the message as a Reactive Messaging message; acknowledging it acknowledges the received message
     */
    public static <T> @NonNull Message<T> incoming(
            io.quarkiverse.reactive.messaging.nats.jetstream.client.message.@NonNull Message<T> message) {
        return incoming(message, AcknowledgeMode.SYNC);
    }

    /**
     * @param message a message received by the client; must not be null
     * @param ackMode how acknowledging the message acknowledges the received message; must not be null
     * @return the message as a Reactive Messaging message; acknowledging it acknowledges the received message
     */
    public static <T> @NonNull Message<T> incoming(
            io.quarkiverse.reactive.messaging.nats.jetstream.client.message.@NonNull Message<T> message,
            @NonNull AcknowledgeMode ackMode) {
        return incoming(message, ackMode, FailureStrategy.NAK, reason -> {
        });
    }

    /**
     * @param message a message received by the client; must not be null
     * @param ackMode how acknowledging the message acknowledges the received message; must not be null
     * @param failureStrategy what nacking the message does; must not be null
     * @param failChannel fails the channel, for the {@link FailureStrategy#FAIL} strategy; must not be null
     * @return the message as a Reactive Messaging message, carrying {@link IncomingMessageMetadata}; acknowledging it
     *         acknowledges the received message
     */
    public static <T> @NonNull Message<T> incoming(
            io.quarkiverse.reactive.messaging.nats.jetstream.client.message.@NonNull Message<T> message,
            @NonNull AcknowledgeMode ackMode,
            @NonNull FailureStrategy failureStrategy,
            @NonNull Consumer<Throwable> failChannel) {
        return new IncomingMessage<>(message,
                toMessaging(message.getMetadata()).with(new IncomingMessageMetadataImpl(message)),
                ackMode, failureStrategy, failChannel);
    }

    /**
     * @param message a Reactive Messaging message to publish; must not be null
     * @return the message as a client message; acknowledging it acknowledges the Reactive Messaging message
     */
    public static <T> io.quarkiverse.reactive.messaging.nats.jetstream.client.message.@NonNull Message<T> outgoing(
            @NonNull Message<T> message) {
        return io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of(message.getPayload(),
                toClient(message.getMetadata()),
                metadata -> message.ack(toMessaging(metadata)),
                (reason, metadata) -> message.nack(reason, toMessaging(metadata)));
    }

    static io.quarkiverse.reactive.messaging.nats.jetstream.client.message.@NonNull Metadata toClient(
            @NonNull Metadata metadata) {
        final var items = new ArrayList<>();
        for (Object item : metadata) {
            if (item instanceof LocalContextMetadata localContext) {
                items.add(new ContextMetadata(localContext.context()));
            } else if (item instanceof TracingMetadata tracing) {
                if (tracing.getCurrentContext() != null) {
                    items.add(new TraceContextMetadata(tracing.getCurrentContext(), tracing.getPreviousContext()));
                }
            } else {
                items.add(item);
            }
        }
        return io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata.from(items);
    }

    static @NonNull Metadata toMessaging(
            io.quarkiverse.reactive.messaging.nats.jetstream.client.message.@NonNull Metadata metadata) {
        final var items = new ArrayList<>();
        for (Object item : metadata) {
            if (item instanceof ContextMetadata(io.vertx.core.Context context)) {
                items.add(new LocalContextMetadata(context));
            } else if (item instanceof TraceContextMetadata(io.opentelemetry.context.Context current, io.opentelemetry.context.Context previous)) {
                items.add(TracingMetadata.with(current, previous));
            } else {
                items.add(item);
            }
        }
        return Metadata.from(items);
    }
}
