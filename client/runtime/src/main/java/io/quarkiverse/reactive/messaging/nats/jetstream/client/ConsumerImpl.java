package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import io.nats.client.*;
import io.nats.client.api.ConsumerInfo;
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
        return pullSubscription(stream, consumer, threadPool(), subscription -> fetch(subscription, timeout, batchSize))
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
        return pullSubscription(stream, consumer, threadPool(), subscription -> fetch(subscription, timeout, batchSize))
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
        return pull(stream, consumer, timeout, batchSize)
                .select().where(Objects::nonNull)
                .onItem().transformToUni(message -> processTracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().<Message<T>> transform(Unchecked.function(message -> deserialize(message)))
                .onFailure().transform(SubscriptionException::new)
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer, @NonNull Duration timeout, int batchSize,
            @NonNull Class<T> clazz) {
        return pull(stream, consumer, timeout, batchSize)
                .select().where(Objects::nonNull)
                .onItem().transformToUni(message -> processTracer.withTrace(context.withProcessingContext(message)))
                .concatenate()
                .onItem().transform(Unchecked.function(message -> deserialize(message, clazz)))
                .onFailure().transform(SubscriptionException::new)
                .emitOn(this::runOnContext);
    }

    @Override
    public @NonNull <T> Multi<Message<T>> subscribe(@NonNull String stream,
            @NonNull String consumer) {
        final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
        final var consumerManagement = new ConsumerManagementImpl(stream, connection, context);
        return Uni.combine().all().unis(jetStream(), consumerManagement.consumer(consumer))
                .asTuple()
                // the consumer lookup emits on the event loop, and creating the dispatcher and binding are blocking
                .emitOn(executorService)
                .onItem()
                .transformToMulti(tuple -> subscribe(stream, consumer, tuple.getItem1(), tuple.getItem2().configuration()))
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
        return Uni.combine().all().unis(jetStream(), consumerManagement.consumer(consumer))
                .asTuple()
                // the consumer lookup emits on the event loop, and creating the dispatcher and binding are blocking
                .emitOn(executorService)
                .onItem()
                .transformToMulti(tuple -> subscribe(stream, consumer, tuple.getItem1(), tuple.getItem2().configuration()))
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

    /**
     * Pulls batches from the consumer until the returned stream is cancelled or fails. Each subscriber gets its own
     * pull subscription and worker thread, both released when the stream terminates.
     */
    private @NonNull Multi<Message<byte[]>> pull(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Duration timeout,
            final int batchSize) {
        return Multi.createFrom().deferred(() -> {
            final var executorService = Executors.newSingleThreadExecutor(ConsumerWorkerThread::new);
            return pullSubscription(stream, consumer, executorService, subscription -> Multi.createBy().repeating()
                    .uni(() -> Uni.createFrom().item(42).runSubscriptionOn(executorService))
                    .whilst(v -> true)
                    .onItem().transformToMultiAndConcatenate(v -> fetch(subscription, timeout, batchSize)))
                    .onTermination().invoke(executorService::shutdown);
        });
    }

    /**
     * Binds a pull subscription to the consumer for each subscriber of the returned stream, and unsubscribes it when
     * the stream terminates, so neither a finished fetch nor a cancelled or failed subscription leaves it behind on
     * the connection. Binding is blocking, so it runs on the given executor.
     */
    private <T> @NonNull Multi<T> pullSubscription(@NonNull final String stream,
            @NonNull final String consumer,
            @NonNull final Executor executor,
            @NonNull final Function<PullSubscription, Multi<T>> streamer) {
        return Multi.createFrom()
                .resourceFromUni(() -> Uni.createFrom().item(Unchecked.supplier(() -> bind(stream, consumer)))
                        .runSubscriptionOn(executor), streamer)
                .withFinalizer((PullSubscription subscription) -> {
                    subscription.release();
                    unsubscribe(subscription.subscription());
                });
    }

    @SuppressWarnings("resource")
    private @NonNull PullSubscription bind(@NonNull final String stream, @NonNull final String consumer)
            throws IOException, JetStreamApiException {
        final var subscription = NativeSubscription.of(connection().jetStream()
                .subscribe(null, PullSubscribeOptions.bind(stream, consumer)));
        try {
            // read once per subscription, not per batch: reading it is a request to the server
            return new PullSubscription(subscription,
                    ConsumerConfiguration.of(subscription.getConsumerInfo().getConsumerConfiguration()));
        } catch (IOException | JetStreamApiException | RuntimeException e) {
            unsubscribe(subscription);
            throw e;
        }
    }

    private void unsubscribe(@NonNull final NativeSubscription subscription) {
        try {
            subscription.unsubscribe();
        } catch (IllegalStateException e) {
            // the connection may already be closed, which removes the subscription too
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
                            ConsumerConfiguration.of(consumerInfo(consumerContext).getConsumerConfiguration())));
                } else {
                    emitter.complete(null);
                }
            } catch (JetStreamStatusException e) {
                emitter.fail(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                emitter.complete(null);
            } catch (IllegalStateException e) {
                emitter.complete(null);
            } catch (Exception e) {
                emitter.fail(e);
            }
        });
    }

    /**
     * The consumer context already read the consumer info when it was created (always for a named consumer), so it
     * is not requested from the server again.
     */
    private @NonNull ConsumerInfo consumerInfo(@NonNull final NativeConsumerContext consumerContext)
            throws IOException, JetStreamApiException {
        final var cached = consumerContext.getCachedConsumerInfo();
        return cached != null ? cached : consumerContext.getConsumerInfo();
    }

    private @NonNull Multi<Message<byte[]>> fetch(
            @NonNull final PullSubscription subscription,
            @Nullable final Duration timeout,
            final int batchSize) {
        return Multi.createFrom().emitter(emitter -> {
            try {
                final var iterator = subscription.subscription().iterate(batchSize, timeout);
                while (!emitter.isCancelled() && iterator.hasNext()) {
                    emitter.emit(io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message.of(
                            NativeMessage.of(iterator.next()),
                            context,
                            subscription.configuration()));
                }
                emitter.complete();
            } catch (Exception failure) {
                // once the stream is cancelled, its finalizer unsubscribes the subscription, which fails a pending pull:
                // nobody is left to tell, and the finalizer may run before the cancellation reaches this emitter, which
                // would then drop the failure as an error. Otherwise, a closed connection fails too, so the subscriber
                // can retry instead of pulling forever
                if (emitter.isCancelled() || subscription.released()) {
                    log.debugf(failure, "Pull ended after the subscription was released: %s", failure.getMessage());
                } else {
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

    @SuppressWarnings("unchecked")
    private <T> @NonNull Message<T> deserialize(@NonNull final Message<byte[]> message) {
        return payloadType(message)
                .filter(payloadType -> !byte[].class.equals(payloadType))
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

    private static final class PullSubscription {
        private final NativeSubscription subscription;
        private final ConsumerConfiguration configuration;
        private volatile boolean released;

        private PullSubscription(@NonNull NativeSubscription subscription, @NonNull ConsumerConfiguration configuration) {
            this.subscription = subscription;
            this.configuration = configuration;
        }

        @NonNull
        NativeSubscription subscription() {
            return subscription;
        }

        @NonNull
        ConsumerConfiguration configuration() {
            return configuration;
        }

        /**
         * Marks the subscription as being unsubscribed by its stream's finalizer, so a pull it fails is not reported
         */
        void release() {
            released = true;
        }

        boolean released() {
            return released;
        }
    }

    private void runOnContext(@NonNull Runnable action) {
        context.runOnContext(action);
    }

    private @NonNull ExecutorService threadPool() {
        return context.threadPool();
    }
}
