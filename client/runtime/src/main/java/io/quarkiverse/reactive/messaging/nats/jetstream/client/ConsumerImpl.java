package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import io.nats.client.*;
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
    private final NativeConnection connection;
    private final Context context;
    private final Serializer serializer;
    private final Tracer receiveTracer;
    private final Tracer processTracer;

    ConsumerImpl(@NonNull final NativeConnection connection,
            @NonNull final Context context,
            @NonNull final Serializer serializer,
            @NonNull final TracerFactory tracerFactory) {
        this.connection = connection;
        this.context = context;
        this.serializer = serializer;
        this.receiveTracer = tracerFactory.create(Operation.RECEIVE);
        this.processTracer = tracerFactory.create(Operation.PROCESS);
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
        return subscribe(stream, consumer, timeout, batchSize, byPayloadTypeHeader());
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull Class<T> clazz) {
        return subscribe(stream, consumer, timeout, batchSize, byClass(clazz));
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer) {
        return subscribe(stream, consumer, byPayloadTypeHeader());
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer,
            @NonNull Class<T> clazz) {
        return subscribe(stream, consumer, byClass(clazz));
    }

    private <T> @NonNull Uni<Message<T>> next(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout,
            @NonNull final Deserializer<T> deserializer) {
        final var messages = consumerContext(stream, consumer)
                .chain(consumerContext -> next(consumerContext, timeout))
                .toMulti();
        return receive(messages, receiveTracer, deserializer)
                .toUni()
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    private <T> @NonNull Multi<Message<T>> fetch(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout,
            final int batchSize,
            @NonNull final Deserializer<T> deserializer) {
        final var messages = pullSubscription(subscription(stream, consumer),
                subscription -> fetch(subscription, timeout, batchSize));
        return receive(messages, receiveTracer, deserializer)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    private <T> @NonNull Multi<Message<T>> subscribe(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout,
            final int batchSize,
            @NonNull final Deserializer<T> deserializer) {
        // the worker thread is created per subscription, so the result can be retried and subscribed to again
        return Multi.createFrom().deferred(() -> {
            final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
            final var messages = pullSubscription(subscription(stream, consumer).runSubscriptionOn(executorService),
                    subscription -> Multi.createBy().repeating()
                            .uni(() -> Uni.createFrom().item(42).runSubscriptionOn(executorService))
                            .whilst(v -> true)
                            .onItem().transformToMultiAndConcatenate(v -> fetch(subscription, timeout, batchSize)));
            return receive(messages, processTracer, deserializer)
                    .emitOn(this::runOnContext)
                    .onTermination().invoke(executorService::shutdown);
        });
    }

    private <T> @NonNull Multi<Message<T>> subscribe(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Deserializer<T> deserializer) {
        // the worker thread is created per subscription, so the result can be retried and subscribed to again
        return Multi.createFrom().deferred(() -> {
            final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
            final var consumerManagement = new ConsumerManagementImpl(stream, connection, context);
            final var messages = Uni.combine().all().unis(jetStream(), consumerManagement.consumer(consumer))
                    .asTuple()
                    .onItem()
                    .transformToMulti(
                            tuple -> subscribe(stream, consumer, tuple.getItem1(), tuple.getItem2().configuration()));
            return receive(messages, processTracer, deserializer)
                    .runSubscriptionOn(executorService)
                    .emitOn(this::runOnContext)
                    .onTermination().invoke(executorService::shutdown);
        });
    }

    /**
     * The receive pipeline shared by {@code next}, {@code fetch} and both {@code subscribe} variants: traces each
     * received message in order, deserializes its payload with the given strategy, and reports failures as
     * {@link SubscriptionException}. Threading is left to the caller.
     */
    private <T> @NonNull Multi<Message<T>> receive(@NonNull final Multi<Message<byte[]>> messages,
            @NonNull final Tracer tracer,
            @NonNull final Deserializer<T> deserializer) {
        return messages
                .onItem().transformToUni(message -> tracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().transform(Unchecked.function(deserializer::deserialize))
                .onFailure().transform(SubscriptionException::new);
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
    private @NonNull Multi<Message<byte[]>> pullSubscription(@NonNull final Uni<NativeSubscription> subscription,
            @NonNull final Function<NativeSubscription, Multi<Message<byte[]>>> messages) {
        return Multi.createFrom().resourceFromUni(() -> subscription, messages)
                .withFinalizer(this::unsubscribe);
    }

    private @NonNull Uni<NativeSubscription> subscription(@NonNull final String stream, @NonNull final String consumer) {
        return jetStream()
                .chain(jetStream -> Uni.createFrom().item(
                        Unchecked.supplier(() -> jetStream.subscribe(null, PullSubscribeOptions.bind(stream, consumer)))))
                .map(NativeSubscription::of);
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
                final var message = consumerContext.next(timeout);
                if (message != null) {
                    emitter.complete(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of(
                            NativeMessage.of(message),
                            context,
                            ConsumerConfiguration.of(consumerContext.getConsumerInfo().getConsumerConfiguration())));
                } else {
                    emitter.complete(null);
                }
            } catch (JetStreamStatusException e) {
                emitter.fail(e);
            } catch (IllegalStateException | InterruptedException e) {
                emitter.complete(null);
            } catch (Exception e) {
                emitter.fail(e);
            }
        });
    }

    private @NonNull Multi<Message<byte[]>> fetch(
            @NonNull final NativeSubscription subscription,
            @Nullable final Duration timeout,
            final int batchSize) {
        return Multi.createFrom().emitter(emitter -> {
            try {
                final var consumerConfiguration = ConsumerConfiguration
                        .of(subscription.getConsumerInfo().getConsumerConfiguration());
                final var iterator = subscription.iterate(batchSize, timeout);
                while (iterator.hasNext()) {
                    emitter.emit(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of(
                            NativeMessage.of(iterator.next()),
                            context,
                            consumerConfiguration));
                }
                emitter.complete();
            } catch (Exception failure) {
                // including the IllegalStateException of a closed connection, which ends a pull subscription instead
                // of repeating the fetch forever; a cancelled fetch fails because its subscription was released
                if (!emitter.isCancelled()) {
                    emitter.fail(failure);
                }
            }
        });
    }

    @SuppressWarnings("resource")
    private @NonNull Multi<Message<byte[]>> subscribe(
            @NonNull String stream,
            @NonNull String consumer,
            @NonNull NativeJetStream jetStream,
            @NonNull ConsumerConfiguration configuration) {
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
                jetStream.subscribe(null, dispatcher, handler, false, PushSubscribeOptions.bind(stream, consumer));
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
     * Deserialization strategy of the receive pipeline: turns a received message into one with a typed payload.
     */
    @FunctionalInterface
    private interface Deserializer<T> {
        @NonNull
        Message<T> deserialize(@NonNull Message<byte[]> message) throws Exception;
    }

    /**
     * Deserializes the payload into the class named by the message's payload type header, or leaves it as a byte array
     * when the header is absent.
     */
    @SuppressWarnings("unchecked")
    private <T> @NonNull Deserializer<T> byPayloadTypeHeader() {
        return message -> payloadType(message)
                .map(payloadType -> (Class<T>) payloadType)
                .map(payloadType -> deserialize(message, payloadType))
                .orElseGet(() -> (Message<T>) message);
    }

    /**
     * Deserializes the payload into the given class.
     */
    private <T> @NonNull Deserializer<T> byClass(@NonNull final Class<T> payloadType) {
        return message -> deserialize(message, payloadType);
    }

    private <T> @NonNull Message<T> deserialize(@NonNull final Message<byte[]> message, @NonNull Class<T> payloadType) {
        return Message.of(deserialize(message.getPayload(), payloadType), message.getMetadata(), message.getAckWithMetadata(),
                message.getNackWithMetadata());
    }

    private <T> @Nullable T deserialize(byte @Nullable [] payload, @NonNull Class<T> payloadType) {
        return payload != null ? serializer.readValue(payload, payloadType) : null;
    }

    private <T> @NonNull Optional<Class<T>> payloadType(final @NonNull Message<byte[]> message) {
        return message.getMetadata(MessageHeaders.class).flatMap(this::payloadType);
    }

    private <T> @NonNull Optional<Class<T>> payloadType(@NonNull final Headers headers) {
        return headers.payloadType();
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
