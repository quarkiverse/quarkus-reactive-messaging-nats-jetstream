package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import io.nats.client.*;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.HeartbeatAlarms;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.*;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.Consumer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.configuration.ConsumerConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.*;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.Operation;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.Tracer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.unchecked.Unchecked;
import lombok.extern.jbosslog.JBossLog;

@JBossLog
class ConsumerImpl implements Consumer {
    private static final String BYTE_ARRAY_TYPE = byte[].class.getName();
    private static final byte[] NAK = "-NAK".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private final NativeConnection connection;
    private final Context context;
    private final Serializer serializer;
    private final PayloadTypes payloadTypes;
    private final Tracer receiveTracer;
    private final Tracer processTracer;
    private final HeartbeatAlarms heartbeatAlarms;

    ConsumerImpl(@NonNull final NativeConnection connection,
            @NonNull final Context context,
            @NonNull final Serializer serializer,
            @NonNull final PayloadTypes payloadTypes,
            @NonNull final TracerFactory tracerFactory,
            @NonNull final HeartbeatAlarms heartbeatAlarms) {
        this.connection = connection;
        this.context = context;
        this.serializer = serializer;
        this.payloadTypes = payloadTypes;
        this.receiveTracer = tracerFactory.create(Operation.RECEIVE);
        this.processTracer = tracerFactory.create(Operation.PROCESS);
        this.heartbeatAlarms = heartbeatAlarms;
    }

    @Override
    public <T> @NonNull Uni<Message<T>> next(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout) {
        return next(stream, consumer, timeout, byPayloadTypeHeader());
    }

    @Override
    public @NonNull <T> Uni<Message<T>> next(@NonNull String stream, @NonNull String consumer, @NonNull Duration timeout,
            @NonNull Class<T> clazz) {
        return next(stream, consumer, timeout, byClass(clazz));
    }

    @Override
    public @NonNull <T> Multi<Message<T>> fetch(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout, final int batchSize) {
        return fetch(stream, consumer, timeout, batchSize, byPayloadTypeHeader());
    }

    @Override
    public @NonNull <T> Multi<Message<T>> fetch(@NonNull String stream,
            @NonNull String consumer,
            @NonNull Duration timeout,
            int batchSize,
            @NonNull Class<T> clazz) {
        return fetch(stream, consumer, timeout, batchSize, byClass(clazz));
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(final @NonNull String stream,
            final @NonNull String consumer,
            final @NonNull Duration timeout,
            final int batchSize) {
        return subscribe(stream, consumer, timeout, batchSize, byPayloadTypeHeader(), this::terminate);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull Class<T> clazz) {
        return subscribe(stream, consumer, timeout, batchSize, byClass(clazz), this::terminate);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull ReceiveFailureHandler onFailure) {
        return subscribe(stream, consumer, timeout, batchSize, byPayloadTypeHeader(), onFailure);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull Class<T> clazz, @NonNull ReceiveFailureHandler onFailure) {
        return subscribe(stream, consumer, timeout, batchSize, byClass(clazz), onFailure);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer) {
        return subscribe(stream, consumer, byPayloadTypeHeader(), false, this::terminate);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribeFailingOnMissedHeartbeats(@NonNull String stream,
            @NonNull String consumer, @NonNull ReceiveFailureHandler onFailure) {
        return subscribe(stream, consumer, byPayloadTypeHeader(), true, onFailure);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer,
            @NonNull Class<T> clazz) {
        return subscribe(stream, consumer, byClass(clazz), false, this::terminate);
    }

    private <T> @NonNull Uni<Message<T>> next(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout,
            @NonNull final Deserializer<T> deserializer) {
        return Uni.createFrom().deferred(() -> {
            final var messages = consumerContext(stream, consumer)
                    .chain(consumerContext -> next(consumerContext, timeout))
                    .toMulti();
            // A message that cannot be delivered is terminated, and fails the result, so that it is not mistaken for
            // no message at all
            final var undeliverable = new AtomicReference<Throwable>();
            return receive(messages, receiveTracer, deserializer, (message, failure) -> {
                undeliverable.set(failure);
                terminate(message, failure);
            })
                    .toUni()
                    .onItem().ifNull().switchTo(() -> undeliverable.get() == null
                            ? Uni.createFrom().nullItem()
                            : Uni.createFrom().failure(new SubscriptionException(undeliverable.get())));
        })
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    private <T> @NonNull Multi<Message<T>> fetch(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout,
            final int batchSize,
            @NonNull final Deserializer<T> deserializer) {
        return Multi.createFrom().deferred(() -> {
            final var undelivered = new Undelivered();
            final var messages = pullSubscription(subscription(stream, consumer), undelivered,
                    subscription -> fetch(subscription, timeout, batchSize, undelivered));
            return undelivered.track(receive(messages, receiveTracer, deserializer, undelivered.settling(this::terminate))
                    .runSubscriptionOn(threadPool())
                    .emitOn(this::runOnContext));
        });
    }

    private <T> @NonNull Multi<Message<T>> subscribe(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout,
            final int batchSize,
            @NonNull final Deserializer<T> deserializer,
            @NonNull final ReceiveFailureHandler onFailure) {
        // the worker thread is created per subscription, so the result can be retried and subscribed to again
        return Multi.createFrom().deferred(() -> {
            final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
            final var undelivered = new Undelivered();
            final var messages = pullSubscription(subscription(stream, consumer).runSubscriptionOn(executorService),
                    undelivered,
                    subscription -> Multi.createBy().repeating()
                            .uni(() -> Uni.createFrom().item(42).runSubscriptionOn(executorService))
                            .whilst(v -> true)
                            .onItem()
                            .transformToMultiAndConcatenate(v -> fetch(subscription, timeout, batchSize, undelivered)
                                    .onCompletion().invoke(() -> pulled(onFailure))));
            return undelivered.track(receive(messages, processTracer, deserializer, undelivered.settling(onFailure))
                    .emitOn(this::runOnContext))
                    .onTermination().invoke(executorService::shutdown);
        });
    }

    private <T> @NonNull Multi<Message<T>> subscribe(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Deserializer<T> deserializer,
            final boolean failOnMissedHeartbeats,
            @NonNull final ReceiveFailureHandler onFailure) {
        // the consumer is looked up and the subscription bound on the client's thread pool; messages are then pushed
        // by the connection's dispatcher, so no thread is kept for the subscription
        return Multi.createFrom().deferred(() -> {
            final var consumerManagement = new ConsumerManagementImpl(stream, connection, context);
            // the lookup does not hop to the client's context, so binding the subscription stays off the event loop
            final var consumerInfo = consumerManagement.consumerInfo(consumer)
                    .onItem().ifNull().failWith(() -> new IllegalStateException(
                            String.format("Consumer '%s' not found in stream '%s'", consumer, stream)));
            final var messages = Uni.combine().all().unis(jetStream(), consumerInfo)
                    .asTuple()
                    .onItem()
                    .transformToMulti(tuple -> subscribe(stream, consumer, tuple.getItem1(),
                            ConsumerConfiguration.of(tuple.getItem2().getConsumerConfiguration()),
                            failOnMissedHeartbeats));
            return receive(messages, processTracer, deserializer, onFailure)
                    .runSubscriptionOn(threadPool())
                    .emitOn(this::runOnContext);
        });
    }

    /**
     * The receive pipeline shared by {@code next}, {@code fetch} and both {@code subscribe} variants: traces each
     * received message in order, deserializes its payload with the given strategy, and reports failures as
     * {@link SubscriptionException}. A message that cannot be deserialized is handed to the given handler and skipped,
     * so it neither fails the stream nor holds up the messages after it. Threading is left to the caller.
     */
    private <T> @NonNull Multi<Message<T>> receive(@NonNull final Multi<Message<byte[]>> messages,
            @NonNull final Tracer tracer,
            @NonNull final Deserializer<T> deserializer,
            @NonNull final ReceiveFailureHandler onFailure) {
        return messages
                .onItem().transformToUni(message -> tracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().transformToUniAndConcatenate(message -> deserialize(message, deserializer, onFailure))
                .onFailure().transform(SubscriptionException::new);
    }

    /**
     * Deserializes the message, or hands it to the failure handler when that fails. Emits null for a message that
     * failed, which drops it from the receive stream.
     */
    private <T> @NonNull Uni<Message<T>> deserialize(@NonNull final Message<byte[]> message,
            @NonNull final Deserializer<T> deserializer,
            @NonNull final ReceiveFailureHandler onFailure) {
        try {
            return Uni.createFrom().item(deserializer.deserialize(message));
        } catch (Exception failure) {
            try {
                onFailure.handle(message, failure);
            } catch (RuntimeException handlerFailure) {
                log.warnf(handlerFailure, "Failed to handle %s, which could not be deserialized: %s", describe(message),
                        handlerFailure.getMessage());
            }
            return Uni.createFrom().nullItem();
        }
    }

    /**
     * The default {@link ReceiveFailureHandler}: terminates a message that cannot be deserialized, or whose payload type
     * cannot be resolved, so that it is not redelivered. The nack ends its processing span with the failure. The receive stream
     * does not wait for the
     * termination, so the messages after it are not held up, and their deserialization stays on the receiving thread.
     */
    private void terminate(@NonNull final Message<byte[]> message, @NonNull final Throwable failure) {
        final var description = describe(message);
        log.warnf(failure, "Terminating %s, it could not be deserialized: %s", description, failure.getMessage());
        message.term(failure)
                .whenComplete((ignored, termFailure) -> {
                    if (termFailure != null) {
                        log.warnf(termFailure, "Failed to terminate %s: %s", description, termFailure.getMessage());
                    }
                });
    }

    private static void pulled(@NonNull final ReceiveFailureHandler onFailure) {
        try {
            onFailure.pulled();
        } catch (RuntimeException e) {
            log.warnf(e, "Failed to report a completed pull: %s", e.getMessage());
        }
    }

    private static @NonNull String describe(@NonNull final Message<byte[]> message) {
        return message.getMetadata(MessageMetadata.class)
                .map(metadata -> String.format("message %d of stream %s (consumer %s)", metadata.streamSequence(),
                        metadata.stream(), metadata.consumer()))
                .orElse("message");
    }

    private @NonNull Uni<NativeConsumerContext> consumerContext(@NonNull final String stream, @NonNull final String consumer) {
        return jetStream()
                .chain(jetStream -> Uni.createFrom().item(
                        Unchecked.supplier(() -> jetStream.getConsumerContext(stream, consumer))))
                .map(NativeConsumerContext::of);
    }

    /**
     * Subscribes to the given pull subscription for each subscriber, and unsubscribes it when the messages read from it
     * complete, fail or are cancelled, so that no subscription is left behind on the connection.
     */
    private @NonNull Multi<Message<byte[]>> pullSubscription(@NonNull final Uni<PullSubscription> subscription,
            @NonNull final Undelivered undelivered,
            @NonNull final Function<PullSubscription, Multi<Message<byte[]>>> messages) {
        return Multi.createFrom().resourceFromUni(() -> subscription, messages)
                .withFinalizer((java.util.function.Consumer<PullSubscription>) pulled -> release(pulled, undelivered));
    }

    /**
     * Binds a pull subscription to the consumer and looks the consumer up once, before any message is taken, so that a
     * failing lookup cannot lose a message that was already taken from the consumer.
     */
    private @NonNull Uni<PullSubscription> subscription(@NonNull final String stream, @NonNull final String consumer) {
        return jetStream()
                .chain(jetStream -> Uni.createFrom().item(
                        Unchecked.supplier(() -> jetStream.subscribe(null, PullSubscribeOptions.bind(stream, consumer)))))
                .map(NativeSubscription::of)
                .map(Unchecked.<NativeSubscription, PullSubscription> function(this::bind));
    }

    private @NonNull PullSubscription bind(@NonNull final NativeSubscription subscription) throws Exception {
        try {
            return new PullSubscription(subscription,
                    ConsumerConfiguration.of(subscription.getConsumerInfo().getConsumerConfiguration()));
        } catch (Exception e) {
            unsubscribe(subscription);
            throw e;
        }
    }

    /**
     * Releases a pull subscription: takes the messages the server already delivered to it but the receive did not take
     * (a pull asks for a whole batch), unsubscribes it, so that the server stops delivering to it, and then naks those
     * messages, and, when the receive was cancelled, the ones it took but did not deliver, so that they are redelivered
     * right away instead of after the ack wait. Nacking before unsubscribing would redeliver them to the same pull.
     */
    private void release(@NonNull final PullSubscription subscription, @NonNull final Undelivered undelivered) {
        final var buffered = new ArrayList<io.nats.client.Message>();
        try {
            io.nats.client.Message message;
            while ((message = subscription.subscription().nextMessage(Duration.ofMillis(1))) != null) {
                if (!message.isStatusMessage()) {
                    buffered.add(message);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // the connection or the subscription may already be closed, or the pull ended
            log.debugf(e, "Stopped taking the messages of a released pull subscription: %s", e.getMessage());
        }
        unsubscribe(subscription.subscription());
        buffered.forEach(this::nakUnbound);
        undelivered.release(this::nakUnbound);
    }

    /**
     * Naks a message whose subscription was unsubscribed, which unbinds the message from the connection, so that
     * {@code nak()} of the NATS client fails: the nak is published to the message's reply subject directly.
     */
    @SuppressWarnings("resource")
    private void nakUnbound(final io.nats.client.@NonNull Message message) {
        try {
            if (message.getReplyTo() != null) {
                connection().publish(message.getReplyTo(), NAK);
            }
        } catch (RuntimeException e) {
            log.debugf(e, "Failed to nak a message of a released pull subscription: %s", e.getMessage());
        }
    }

    private void unsubscribe(@NonNull final NativeSubscription subscription) {
        try {
            subscription.unsubscribe();
        } catch (RuntimeException e) {
            // the connection may already be closed, which removes its subscriptions too
            log.debugf(e, "Failed to unsubscribe: %s", e.getMessage());
        }
    }

    private @NonNull Uni<Message<byte[]>> next(
            @NonNull final NativeConsumerContext consumerContext, @NonNull final Duration timeout) {
        return Uni.createFrom().emitter(emitter -> {
            try {
                // resolved before the message is taken, so that a failing lookup cannot lose a taken message
                final var consumerConfiguration = consumerConfiguration(consumerContext);
                final var message = consumerContext.next(timeout);
                if (message != null) {
                    emitter.complete(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of(
                            NativeMessage.of(message),
                            context,
                            consumerConfiguration));
                } else if (connection().getStatus() == Connection.Status.CLOSED) {
                    // the NATS client returns no message when it cannot pull because the connection is closed
                    emitter.fail(new IllegalStateException("Connection closed"));
                } else {
                    emitter.complete(null);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                emitter.fail(e);
            } catch (Exception e) {
                // including the IllegalStateException of a connection that closed while waiting
                emitter.fail(e);
            }
        });
    }

    /**
     * The consumer's configuration from the information the consumer context looked up when it was created. It is only
     * asked from the server when the context has none, and always before a message is taken.
     */
    private @NonNull ConsumerConfiguration consumerConfiguration(@NonNull final NativeConsumerContext consumerContext)
            throws Exception {
        final var cached = consumerContext.getCachedConsumerInfo();
        return ConsumerConfiguration
                .of((cached != null ? cached : consumerContext.getConsumerInfo()).getConsumerConfiguration());
    }

    /**
     * Takes up to a batch of messages from the pull subscription. A cancelled fetch takes no further messages, and
     * a message taken when the fetch was cancelled is nacked, so that it is redelivered right away.
     */
    private @NonNull Multi<Message<byte[]>> fetch(
            @NonNull final PullSubscription subscription,
            @Nullable final Duration timeout,
            final int batchSize,
            @NonNull final Undelivered undelivered) {
        return Multi.createFrom().emitter(emitter -> {
            try {
                final var iterator = subscription.subscription().iterate(batchSize, timeout);
                while (!emitter.isCancelled() && iterator.hasNext()) {
                    final var message = iterator.next();
                    if (emitter.isCancelled()) {
                        nak(message);
                        return;
                    }
                    undelivered.taken(message);
                    emitter.emit(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of(
                            NativeMessage.of(message),
                            context,
                            subscription.configuration()));
                }
                if (!emitter.isCancelled()) {
                    emitter.complete();
                }
            } catch (Exception failure) {
                // including the IllegalStateException of a closed connection, which ends a pull subscription instead
                // of repeating the fetch forever; a cancelled fetch fails because its subscription was released
                if (!emitter.isCancelled()) {
                    emitter.fail(failure);
                }
            }
        });
    }

    private static void nak(final io.nats.client.@NonNull Message message) {
        try {
            message.nak();
        } catch (RuntimeException e) {
            log.debugf(e, "Failed to nak a message of a cancelled fetch: %s", e.getMessage());
        }
    }

    /**
     * The messages a pull receive took from its subscription but has not delivered to its subscriber yet, waiting in
     * the buffers of the receive pipeline. When the subscriber cancels, they are nacked, so that they are redelivered
     * right away instead of after the consumer's ack wait.
     */
    private static final class Undelivered {
        private final Map<Long, io.nats.client.Message> messages = new ConcurrentHashMap<>();
        private volatile boolean cancelled;

        void taken(final io.nats.client.@NonNull Message message) {
            messages.put(message.metaData().consumerSequence(), message);
        }

        void settled(@NonNull final Message<?> message) {
            message.getMetadata(MessageMetadata.class)
                    .ifPresent(metadata -> messages.remove(metadata.consumerSequence()));
        }

        /**
         * @return the handler, also marking the message it handles as settled
         */
        @NonNull
        ReceiveFailureHandler settling(@NonNull final ReceiveFailureHandler onFailure) {
            return (message, failure) -> {
                settled(message);
                onFailure.handle(message, failure);
            };
        }

        /**
         * Marks each message reaching the subscriber as delivered, and notes a cancellation, so that releasing the pull
         * subscription naks the undelivered messages.
         */
        <T> @NonNull Multi<Message<T>> track(@NonNull final Multi<Message<T>> received) {
            return received.onItem().invoke(this::settled)
                    .onCancellation().invoke(() -> cancelled = true);
        }

        /**
         * Naks the undelivered messages if the receive was cancelled; otherwise they are still on their way to the
         * subscriber.
         */
        void release(final java.util.function.@NonNull Consumer<io.nats.client.Message> nak) {
            if (cancelled) {
                messages.values().forEach(nak);
                messages.clear();
            }
        }
    }

    @SuppressWarnings("resource")
    private @NonNull Multi<Message<byte[]>> subscribe(
            @NonNull String stream,
            @NonNull String consumer,
            @NonNull NativeJetStream jetStream,
            @NonNull ConsumerConfiguration configuration,
            boolean failOnMissedHeartbeats) {
        return Multi.createFrom().emitter(emitter -> {
            final MessageHandler handler = msg -> {
                if (!msg.isStatusMessage()) {
                    emitter.emit(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of(
                            NativeMessage.of(msg),
                            context,
                            configuration));
                }
            };
            // The NATS client registers the handler of a subscription only after subscribing, so a message the server
            // delivers in between (one already waiting for the consumer) goes to the default handler of the dispatcher,
            // and would be dropped without one. The dispatcher only serves this subscription, so it is the same handler.
            // The dispatcher keeps a thread of the connection executor until it is closed, so it is closed (which also
            // unsubscribes the subscription) when the subscription terminates
            final var dispatcher = connection().createDispatcher(handler);
            emitter.onTermination(() -> closeDispatcher(dispatcher));
            try {
                final var subscription = jetStream.subscribe(null, dispatcher, handler, false,
                        PushSubscribeOptions.bind(stream, consumer));
                if (failOnMissedHeartbeats) {
                    // Missed idle heartbeats (only when the consumer has one) mean the consumer stopped delivering, for
                    // example because the server removed it while the connection was down, so the subscription fails
                    final var unregister = heartbeatAlarms.register(subscription,
                            () -> emitter.fail(new HeartbeatAlarmException(stream, consumer)));
                    emitter.onTermination(() -> {
                        unregister.run();
                        closeDispatcher(dispatcher);
                    });
                }
                log.debugf("Subscribed to push consumer '%s' on stream '%s'", consumer, stream);
            } catch (Exception e) {
                emitter.fail(e);
            }
        });
    }

    @SuppressWarnings("resource")
    private void closeDispatcher(@NonNull Dispatcher dispatcher) {
        try {
            connection().closeDispatcher(dispatcher);
        } catch (RuntimeException e) {
            // the connection may already be closed, which closes the dispatcher too
            log.debugf(e, "Failed to close dispatcher: %s", e.getMessage());
        }
    }

    /**
     * A pull subscription bound to a consumer, with the consumer's configuration looked up when it was bound.
     */
    private record PullSubscription(@NonNull NativeSubscription subscription,
            @NonNull ConsumerConfiguration configuration) {
    }

    /**
     * Deserialization strategy of the receive pipeline: turns a received message into one with a typed payload.
     */
    @FunctionalInterface
    private interface Deserializer<T> {
        @NonNull
        Message<T> deserialize(@NonNull Message<byte[]> message) throws Exception;
    }

    /**
     * Deserializes the payload into the class named by the message's payload type header, or leaves it as a byte array
     * when the header is absent or names a byte array. The header is honoured only for {@link PayloadTypes allowed}
     * classes; any other type fails the message with a {@link PayloadTypeException}. An empty payload is read as null.
     */
    @SuppressWarnings("unchecked")
    private <T> @NonNull Deserializer<T> byPayloadTypeHeader() {
        return message -> {
            if (isEmpty(message.getPayload())) {
                return message.withPayload(null);
            }
            final var payloadTypeName = payloadTypeName(message);
            if (payloadTypeName.isEmpty() || BYTE_ARRAY_TYPE.equals(payloadTypeName.get())) {
                return (Message<T>) message;
            }
            final Class<T> payloadType = payloadTypes.<T> resolve(payloadTypeName.get())
                    .orElseThrow(() -> new PayloadTypeException(payloadTypeName.get()));
            return deserialize(message, payloadType);
        };
    }

    /**
     * Deserializes the payload into the given class, ignoring the payload type header. An empty payload is read as
     * null.
     */
    private <T> @NonNull Deserializer<T> byClass(@NonNull final Class<T> payloadType) {
        return message -> deserialize(message, payloadType);
    }

    private <T> @NonNull Message<T> deserialize(@NonNull final Message<byte[]> message, @NonNull Class<T> payloadType) {
        return message.withPayload(deserialize(message.getPayload(), payloadType));
    }

    private <T> @Nullable T deserialize(byte @Nullable [] payload, @NonNull Class<T> payloadType) {
        return isEmpty(payload) ? null : serializer.readValue(payload, payloadType);
    }

    private static boolean isEmpty(byte @Nullable [] payload) {
        return payload == null || payload.length == 0;
    }

    private static @NonNull Optional<String> payloadTypeName(final @NonNull Message<byte[]> message) {
        return message.getMetadata(MessageHeaders.class)
                .map(headers -> headers.get(Headers.MESSAGE_TYPE_HEADER))
                .filter(values -> !values.isEmpty())
                .map(List::getFirst);
    }

    @SuppressWarnings("resource")
    private @NonNull Uni<NativeJetStream> jetStream() {
        return Uni.createFrom().item(Unchecked.supplier(connection()::jetStream))
                .map(NativeJetStreamDelegate::new);
    }

    private @NonNull NativeConnection connection() {
        return connection;
    }

    private void runOnContext(@NonNull Runnable action) {
        context.runOnContext(action);
    }

    private @NonNull ExecutorService threadPool() {
        return context.threadPool();
    }
}
