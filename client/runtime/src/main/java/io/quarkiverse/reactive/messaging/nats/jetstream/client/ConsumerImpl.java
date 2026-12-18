package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
        return consumerContext(stream, consumer)
                .chain(consumerContext -> next(consumerContext, timeout))
                .onItem().ifNotNull().transformToUni(message -> receiveTracer.withTrace(context.withProcessingContext(message)))
                .onItem().ifNotNull().<Message<T>> transform(Unchecked.function(message -> deserialize(message)))
                .onFailure().transform(SubscriptionException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull <T> Uni<Message<T>> next(@NonNull String stream, @NonNull String consumer, @NonNull Duration timeout,
            @NonNull Class<T> clazz) {
        return consumerContext(stream, consumer)
                .chain(consumerContext -> next(consumerContext, timeout))
                .onItem().ifNotNull().transformToUni(message -> receiveTracer.withTrace(context.withProcessingContext(message)))
                .onItem().ifNotNull().transform(Unchecked.function(message -> deserialize(message, clazz)))
                .onFailure().transform(SubscriptionException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> fetch(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout, final int batchSize) {
        return subscription(stream, consumer)
                .onItem().transformToMulti(subscription -> fetch(subscription, timeout, batchSize))
                .onItem().transformToUni(message -> receiveTracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().<Message<T>> transform(Unchecked.function(message -> deserialize(message)))
                .onFailure().transform(SubscriptionException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> fetch(@NonNull String stream,
            @NonNull String consumer,
            @NonNull Duration timeout,
            int batchSize,
            @NonNull Class<T> clazz) {
        return subscription(stream, consumer)
                .onItem().transformToMulti(subscription -> fetch(subscription, timeout, batchSize))
                .onItem().transformToUni(message -> receiveTracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().transform(Unchecked.function(message -> deserialize(message, clazz)))
                .onFailure().transform(SubscriptionException::new)
                .runSubscriptionOn(threadPool())
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(final @NonNull String stream,
            final @NonNull String consumer,
            final @NonNull Duration timeout,
            final int batchSize) {
        final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
        return subscription(stream, consumer)
                .runSubscriptionOn(executorService)
                .onItem().transformToMulti(subscription -> Multi.createBy().repeating()
                        .uni(() -> Uni.createFrom().item(42).runSubscriptionOn(executorService))
                        .whilst(v -> true)
                        .onItem().transformToMultiAndConcatenate(v -> fetch(subscription, timeout, batchSize)))
                .select().where(Objects::nonNull)
                .onItem().transformToUni(message -> processTracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().<Message<T>> transform(Unchecked.function(message -> deserialize(message)))
                .onFailure().transform(SubscriptionException::new)
                .emitOn(this::runOnContext)
                .onTermination().invoke(executorService::shutdown);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull Class<T> clazz) {
        final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
        return subscription(stream, consumer)
                .runSubscriptionOn(executorService)
                .onItem().transformToMulti(subscription -> Multi.createBy().repeating()
                        .uni(() -> Uni.createFrom().item(42).runSubscriptionOn(executorService))
                        .whilst(v -> true)
                        .onItem().transformToMultiAndConcatenate(v -> fetch(subscription, timeout, batchSize)))
                .select().where(Objects::nonNull)
                .onItem().transformToUni(message -> processTracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().transform(Unchecked.function(message -> deserialize(message, clazz)))
                .onFailure().transform(SubscriptionException::new)
                .emitOn(this::runOnContext)
                .onTermination().invoke(executorService::shutdown);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer) {
        final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
        final var consumerManagement = new ConsumerManagementImpl(stream, connection, context);
        // the lookup does not hop to the client's context, so binding the subscription stays off the event loop
        return Uni.combine().all().unis(jetStream(), consumerManagement.consumerInfo(consumer))
                .asTuple()
                .onItem()
                .transformToMulti(tuple -> subscribe(stream, consumer, tuple.getItem1(),
                        ConsumerConfiguration.of(tuple.getItem2().getConsumerConfiguration())))
                .select().where(Objects::nonNull)
                .onItem().transformToUni(message -> processTracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().<Message<T>> transform(Unchecked.function(message -> deserialize(message)))
                .onFailure().transform(SubscriptionException::new)
                .runSubscriptionOn(executorService)
                .emitOn(this::runOnContext)
                .onTermination().invoke(executorService::shutdown);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer,
            @NonNull Class<T> clazz) {

        final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
        final var consumerManagement = new ConsumerManagementImpl(stream, connection, context);
        // the lookup does not hop to the client's context, so binding the subscription stays off the event loop
        return Uni.combine().all().unis(jetStream(), consumerManagement.consumerInfo(consumer))
                .asTuple()
                .onItem()
                .transformToMulti(tuple -> subscribe(stream, consumer, tuple.getItem1(),
                        ConsumerConfiguration.of(tuple.getItem2().getConsumerConfiguration())))
                .select().where(Objects::nonNull)
                .onItem().transformToUni(message -> processTracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().transform(Unchecked.function(message -> deserialize(message, clazz)))
                .onFailure().transform(SubscriptionException::new)
                .runSubscriptionOn(executorService)
                .emitOn(this::runOnContext)
                .onTermination().invoke(executorService::shutdown);
    }

    private @NonNull Uni<NativeConsumerContext> consumerContext(@NonNull final String stream, @NonNull final String consumer) {
        return jetStream()
                .chain(jetStream -> Uni.createFrom().item(
                        Unchecked.supplier(() -> jetStream.getConsumerContext(stream, consumer))))
                .map(NativeConsumerContext::of);
    }

    private @NonNull Uni<NativeSubscription> subscription(@NonNull final String stream, @NonNull final String consumer) {
        return jetStream()
                .chain(jetStream -> Uni.createFrom().item(
                        Unchecked.supplier(() -> jetStream.subscribe(null, PullSubscribeOptions.bind(stream, consumer)))))
                .map(NativeSubscription::of);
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
            } catch (IllegalStateException e) {
                emitter.complete(); // when the connection is closed
            } catch (Exception failure) {
                emitter.fail(failure);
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

    @SuppressWarnings("unchecked")
    private <T> @NonNull Message<T> deserialize(@NonNull final Message<byte[]> message) {
        return payloadType(message)
                .map(payloadType -> (Class<T>) payloadType)
                .map(payloadType -> deserialize(message, payloadType))
                .orElseGet(() -> (Message<T>) message);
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
