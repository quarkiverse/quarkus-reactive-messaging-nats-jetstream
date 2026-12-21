package io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply;

import static io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration.DEFAULT_DATASOURCE;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.inject.Instance;

import org.eclipse.microprofile.reactive.messaging.Message;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.PublishException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.api.Consumer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.MessageHeaders;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.PublishHeaders;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.PublisherChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.message.Messages;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.subscription.Cancellable;
import io.smallrye.mutiny.tuples.Tuple2;
import io.smallrye.reactive.messaging.EmitterConfiguration;
import io.smallrye.reactive.messaging.providers.extension.MutinyEmitterImpl;
import io.smallrye.reactive.messaging.providers.helpers.CDIUtils;
import lombok.extern.jbosslog.JBossLog;

/**
 * Default {@link RequestReply} implementation. Requests are published with the standard SmallRye emitter path on
 * the annotated channel; a lazily created ephemeral push consumer receives replies, matches them by correlation id and
 * completes or fails the outstanding call. Unmatched replies (including traffic from other requestor instances) are
 * acknowledged and dropped. If the reply subscription fails, it is transparently re-created on the next request.
 */
@JBossLog
public class RequestReplyImpl<Req, Rep> extends MutinyEmitterImpl<Req> implements RequestReply<Req, Rep> {
    private final Instance<Client> clients;
    private final PublisherChannelConfiguration channelConfiguration;
    private final Map<String, PendingReply<Rep>> pendingReplies;

    private final AtomicReference<Uni<ReplySubscription>> subscriptionReference = new AtomicReference<>();

    public RequestReplyImpl(final EmitterConfiguration config,
            final Instance<Client> clients,
            final PublisherChannelConfiguration channelConfiguration) {
        super(config, 1024L);
        this.clients = clients;
        this.channelConfiguration = channelConfiguration;
        this.pendingReplies = new ConcurrentHashMap<>();
    }

    @Override
    public Uni<Rep> request(final Req payload) {
        final Message<Req> message = Message.of(payload);
        return request(message).onItem().transform(Message::getPayload);
    }

    @Override
    public Map<String, PendingReply<Rep>> getPendingReplies() {
        return pendingReplies;
    }

    /**
     * The correlation id is generated and the pending reply registered per subscription, so that a resubscription
     * (for example a retry after a timeout) is a new request with its own pending reply.
     */
    @Override
    public <M extends Message<? extends Req>> Uni<Message<Rep>> request(final M message) {
        final var timeout = timeout();
        return Uni.createFrom().deferred(() -> {
            final var pendingReply = PendingReply.<Rep> builder()
                    .correlationId(channelConfiguration.replyCorrelationIdHandler().generate())
                    .createdAt(Instant.now()).future(new CompletableFuture<>()).build();
            pendingReplies.put(pendingReply.correlationId(), pendingReply);
            return subscription()
                    .chain(subscription -> {
                        final var publish = sendMessage(withCorrelationId(message, pendingReply.correlationId()))
                                .onItem()
                                .invoke(() -> log.debugf("Published request with correlation id '%s' on channel '%s'",
                                        pendingReply.correlationId(), channelConfiguration.name()))
                                .onFailure()
                                .transform(failure -> new PublishException(
                                        String.format("Failed to publish request on channel '%s'",
                                                channelConfiguration.name()),
                                        failure));
                        final var reply = Uni.createFrom().completionStage(pendingReply.future());
                        return Uni.combine().all().unis(publish, reply).asTuple().map(Tuple2::getItem2);
                    })
                    .ifNoItem().after(timeout)
                    .failWith(() -> new TimeoutException(pendingReply.correlationId(), timeout.toMillis()))
                    .onTermination().invoke(() -> pendingReplies.remove(pendingReply.correlationId()));
        });
    }

    @SuppressWarnings("unchecked")
    private <M extends Message<? extends Req>> M withCorrelationId(final M message, final String correlationId) {
        final var headers = message.getMetadata(PublishHeaders.class).orElseGet(PublishHeaders::of);
        headers.setCorrelationId(correlationId);
        headers.setReplySubject(replySubject());
        final var newMetadata = message.getMetadata().with(headers);
        return (M) message.withMetadata(newMetadata);
    }

    private String replySubject() {
        return channelConfiguration.replySubject()
                .orElseGet(() -> channelConfiguration.subject() + RequestReply.DEFAULT_REPLY_SUBJECT_SUFFIX);
    }

    private Duration timeout() {
        final var timeout = channelConfiguration.replyTimeout().orElse(DEFAULT_TIMEOUT);
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException(
                    "reply.timeout must be a positive number of milliseconds for channel '" + channelConfiguration.name()
                            + "'");
        }
        return timeout;
    }

    private Duration inactiveThreshold() {
        final var inactiveThreshold = channelConfiguration.replyInactiveThreshold().orElse(DEFAULT_INACTIVE_THRESHOLD);
        if (inactiveThreshold.isNegative()) {
            throw new IllegalArgumentException(
                    "reply.inactive-threshold must not be negative for channel '" + channelConfiguration.name() + "'");
        }
        return inactiveThreshold;
    }

    private void onReply(final Message<Rep> message) {
        try {
            final Optional<String> correlationId = message.getMetadata(MessageHeaders.class)
                    .flatMap(MessageHeaders::correlationId)
                    .flatMap(id -> channelConfiguration.replyCorrelationIdHandler().parse(id));
            if (correlationId.isEmpty() || !pendingReplies.containsKey(correlationId.get())) {
                log.debugf("Dropping unmatched reply with subject '%s' and correlation id '%s' on channel '%s'",
                        message.getMetadata(MessageHeaders.class).flatMap(MessageHeaders::subject).orElse("?"),
                        correlationId.orElse("?"), channelConfiguration.name());
                return;
            }
            log.debugf("Received reply with correlation id '%s' on channel '%s'", correlationId.get(),
                    channelConfiguration.name());
            Optional.ofNullable(pendingReplies.get(correlationId.get())).filter(pending -> !pending.done())
                    .ifPresent(pending -> {
                        final Rep payload = message.getPayload();
                        channelConfiguration.replyFailureHandler()
                                .flatMap(failureHandler -> failureHandler.failure(payload))
                                .ifPresentOrElse(pending::fail, () -> pending.complete(message));
                    });
        } finally {
            ackQuietly(message);
        }
    }

    /**
     * The reply subscription shared by all requests, created on the first request. Creating it is asynchronous and
     * happens once: concurrent first requests wait for the same in-flight creation. A failed creation is forgotten, so
     * the next request tries again.
     */
    private Uni<ReplySubscription> subscription() {
        while (true) {
            final var existing = subscriptionReference.get();
            if (existing != null) {
                return existing;
            }
            final var self = new AtomicReference<Uni<ReplySubscription>>();
            final Uni<ReplySubscription> created = Uni.createFrom().deferred(() -> startSubscription(self))
                    .onFailure().invoke(failure -> subscriptionReference.compareAndSet(self.get(), null))
                    .memoize().indefinitely();
            self.set(created);
            if (subscriptionReference.compareAndSet(null, created)) {
                return created;
            }
        }
    }

    private Uni<ReplySubscription> startSubscription(AtomicReference<Uni<ReplySubscription>> self) {
        final Client client = client();
        return addConsumer(client).map(consumer -> {
            log.debugf("Starting reply subscription of consumer '%s' for channel '%s'", consumer.name(),
                    channelConfiguration.name());
            try {
                final var cancellable = client.<Rep> subscribe(channelConfiguration.stream(), consumer.name())
                        .map(Messages::incoming)
                        .subscribe().with(this::onReply, failure -> onSubscriptionFailure(self.get(), failure));
                return new ReplySubscription(client, consumer, cancellable);
            } catch (RuntimeException failure) {
                deleteConsumer(client, consumer);
                throw failure;
            }
        });
    }

    private void onSubscriptionFailure(final Uni<ReplySubscription> subscription, final Throwable failure) {
        log.warnf(failure,
                "JetStream request/reply reply consumer for channel '%s' failed; it will restart on the next request",
                channelConfiguration.name());
        if (subscriptionReference.compareAndSet(subscription, null)) {
            stop(subscription);
        }
    }

    private Client client() {
        return CDIUtils.getInstanceById(clients, channelConfiguration.datasource().orElse(DEFAULT_DATASOURCE)).get();
    }

    private Uni<Consumer> addConsumer(Client client) {
        final var consumerName = "rr-reply-" + channelConfiguration.name() + "-" + UUID.randomUUID();
        final var deliverSubject = "_js_reply." + consumerName;
        final var configuration = new ConsumerConfiguration(consumerName, replySubject(), deliverSubject,
                Optional.of(inactiveThreshold()));
        return client.consumerManagement(channelConfiguration.stream()).addIfAbsent(configuration)
                .onItem().invoke(consumer -> log.debugf("Created reply consumer '%s' for channel '%s'", consumer.name(),
                        channelConfiguration.name()));
    }

    /**
     * Cancels the reply subscription and deletes its consumer. The next request creates a new one.
     */
    public void reset() {
        final var subscription = subscriptionReference.getAndSet(null);
        if (subscription != null) {
            stop(subscription);
        }
    }

    /**
     * Resets the reply subscription and fails all outstanding requests.
     */
    public void close() {
        reset();
        final var failure = new IllegalStateException(
                String.format("Request/reply emitter of channel '%s' is closed", channelConfiguration.name()));
        pendingReplies.values().forEach(pending -> pending.fail(failure));
    }

    /**
     * Stops a reply subscription once it is created, or right away if it already is. A subscription that failed to be
     * created has nothing to stop.
     */
    private void stop(final Uni<ReplySubscription> subscription) {
        subscription.subscribe().with(replySubscription -> {
            try {
                replySubscription.cancellable().cancel();
            } catch (RuntimeException e) {
                log.debugf(e, "Failed to cancel reply subscription of channel '%s'", channelConfiguration.name());
            }
            deleteConsumer(replySubscription.client(), replySubscription.consumer());
        }, failure -> {
            // the subscription was never created
        });
    }

    private void deleteConsumer(final Client client, final Consumer consumer) {
        try {
            client.consumerManagement(channelConfiguration.stream()).delete(consumer.name()).subscribe().with(
                    unused -> log.debugf("Deleted reply consumer '%s' for channel '%s'", consumer.name(),
                            channelConfiguration.name()),
                    failure -> log.debugf(failure, "Failed to delete reply consumer '%s' for channel '%s'; NATS "
                            + "reclaims it once it is inactive", consumer.name(), channelConfiguration.name()));
        } catch (RuntimeException e) {
            // for example the client is already closed on shutdown
            log.debugf(e, "Failed to delete reply consumer '%s' for channel '%s'; NATS reclaims it once it is inactive",
                    consumer.name(), channelConfiguration.name());
        }
    }

    private void ackQuietly(final Message<Rep> message) {
        try {
            final var future = message.ack();
            if (future != null) {
                // non-blocking: the reply listener runs on a Vert.x event loop and must not be parked here
                future.toCompletableFuture().whenComplete((unused, failure) -> {
                    if (failure != null) {
                        log.debugf(failure, "Failed to acknowledge reply message");
                    }
                });
            }
        } catch (RuntimeException e) {
            log.debugf(e, "Failed to start acknowledging reply message");
        }
    }

    private record ReplySubscription(Client client, Consumer consumer, Cancellable cancellable) {
    }
}
