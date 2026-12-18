package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import io.nats.client.JetStream;
import io.nats.client.PublishOptions;
import io.nats.client.api.PublishAck;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.*;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.Operation;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.Tracer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.unchecked.Unchecked;
import lombok.extern.jbosslog.JBossLog;

@JBossLog
class PublisherImpl implements Publisher {
    private final NativeConnection connection;
    private final Context context;
    private final Serializer serializer;
    private final Tracer tracer;

    PublisherImpl(@NonNull final NativeConnection connection,
            @NonNull final Context context,
            @NonNull final Serializer serializer,
            @NonNull final TracerFactory tracerFactory) {
        this.connection = connection;
        this.context = context;
        this.serializer = serializer;
        this.tracer = tracerFactory.create(Operation.PUBLISH);
    }

    @Override
    public <T> @NonNull Uni<Message<T>> publish(
            @NonNull final Message<T> message,
            @NonNull final String stream,
            @NonNull final String subject) {
        return serializedWithMetadata(message, stream, subject)
                .chain(serialized -> tracer.withTrace(serialized, this::publish))
                .chain(this::acknowledge)
                .map(m -> map(message.getPayload(), m))
                .runSubscriptionOn(threadPool())
                // After runSubscriptionOn, so that a publish rejected by a full thread pool is not acknowledged too
                .onFailure().recoverWithUni(failure -> notAcknowledge(message, failure))
                .emitOn(this::runOnContext);
    }

    private <T> @NonNull Message<T> map(final @Nullable T payload, final @NonNull Message<byte[]> message) {
        return Message.of(payload,
                message.getMetadata(), message.getAckWithMetadata(), message.getNackWithMetadata());
    }

    private Uni<Message<byte[]>> publish(@NonNull final Message<byte[]> message) {
        return jetStream()
                .chain(jetStream -> publish(jetStream, message))
                .map(Unchecked.function(publishAck -> {
                    final var metadata = message.getMetadata().with(AcknowledgeMetadata.of(publishAck));
                    return message.withMetadata(metadata);
                }));
    }

    private Uni<PublishAck> publish(@NonNull JetStream jetStream, @NonNull final Message<byte[]> message) {
        return Uni.createFrom().item(Unchecked.supplier(() -> {
            final var headers = message.getMetadata(PublishHeaders.class)
                    .orElseThrow(() -> new IllegalArgumentException("Headers is required"));
            return jetStream.publish(
                    headers.subject().orElseThrow(() -> new IllegalArgumentException("Subject header is required")),
                    headers.to(),
                    message.getPayload(),
                    PublishOptions.builder()
                            .messageId(headers.messageId()
                                    .orElseThrow(() -> new IllegalArgumentException("MessageId is required")))
                            .expectedStream(headers.stream()
                                    .orElseThrow(() -> new IllegalArgumentException("Stream header is required")))
                            .build());
        }));
    }

    private <T> @NonNull Uni<Message<byte[]>> serializedWithMetadata(@NonNull final Message<T> message,
            @NonNull final String stream,
            @NonNull final String subject) {
        return Uni.createFrom().item(Unchecked.supplier(() -> {
            // A copy, so that the caller's headers stay unchanged and a republished message gets a fresh message id
            final var headers = PublishHeaders.of();
            message.getMetadata(PublishHeaders.class).ifPresent(headers::putAll);
            if (headers.messageId().isEmpty()) {
                headers.setMessageId(UUID.randomUUID().toString());
            }
            headers.setStream(stream);
            headers.setSubject(subject(message, subject));

            message.getMetadata(MessageHeaders.class)
                    .flatMap(MessageHeaders::correlationId)
                    .ifPresent(headers::setCorrelationId);

            if (message.getPayload() != null) {
                headers.setPayloadType(message.getPayload().getClass());
            }

            final var metadata = message.getMetadata(ContextMetadata.class)
                    .map(contextMetadata -> message.getMetadata().with(headers))
                    .orElseGet(() -> ContextMetadata.capture(message.getMetadata().with(headers)));

            return Message.of(serializer.toBytes(message.getPayload()),
                    metadata,
                    message.getAckWithMetadata(),
                    message.getNackWithMetadata());
        }));
    }

    private <T> @NonNull String subject(@NonNull final Message<T> message, @NonNull final String subject) {
        final var result = message.getMetadata(PublishHeaders.class)
                .flatMap(PublishHeaders::subject)
                .or(() -> replySubject(message, subject))
                .orElse(subject);
        if (!Subjects.matches(subject, result)) {
            throw new IllegalArgumentException(
                    String.format("Subject %s does not match the subject pattern %s", result, subject));
        }
        return result;
    }

    /**
     * A reply to a received request carries the requestor's advertised reply subject. It is used only when the
     * subject pattern the message is published with covers it, so that a message merely produced from a request (and
     * carrying its headers) is published to its own subject.
     */
    private <T> @NonNull Optional<String> replySubject(@NonNull final Message<T> message, @NonNull final String subject) {
        return message.getMetadata(MessageHeaders.class)
                .flatMap(MessageHeaders::replySubject)
                .filter(replySubject -> Subjects.matches(subject, replySubject));
    }

    private <T> @NonNull Uni<Message<T>> acknowledge(final @NonNull Message<T> message) {
        return Uni.createFrom().completionStage(message.ack())
                .onItem().transform(v -> message);
    }

    private <T> @NonNull Uni<Message<T>> notAcknowledge(@NonNull Message<T> message, @NonNull final Throwable throwable) {
        // The failure is recovered after the nack, so this is the only trace of it (e.g. a replier publishing to a
        // reply subject no stream covers)
        log.warnf(throwable, "Failed to publish message: %s", throwable.getMessage());
        return Uni.createFrom().completionStage(message.nack(new PublishException(throwable)))
                .map(ignore -> message)
                .onFailure().invoke(failure -> log.warnf(failure, "Message not acknowledged: %s", failure.getMessage()));
    }

    private @NonNull Uni<NativeJetStream> jetStream() {
        return Uni.createFrom().item(Unchecked.supplier(connection::jetStream))
                .map(NativeJetStreamDelegate::new);
    }

    private void runOnContext(@NonNull Runnable action) {
        context.runOnContext(action);
    }

    private @NonNull ExecutorService threadPool() {
        return context.threadPool();
    }
}
