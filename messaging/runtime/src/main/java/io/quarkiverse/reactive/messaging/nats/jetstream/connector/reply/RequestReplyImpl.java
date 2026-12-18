package io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply;

import static io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration.DEFAULT_DATASOURCE;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import jakarta.enterprise.inject.Instance;

import org.eclipse.microprofile.reactive.messaging.Message;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Datasources;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.PublishException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.api.Consumer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.MessageHeaders;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.PublishHeaders;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.PublisherChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.message.Messages;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.subscription.Cancellable;
import io.smallrye.mutiny.tuples.Tuple2;
import io.smallrye.mutiny.unchecked.Unchecked;
import io.smallrye.reactive.messaging.EmitterConfiguration;
import io.smallrye.reactive.messaging.providers.extension.MutinyEmitterImpl;
import lombok.extern.jbosslog.JBossLog;

/**
 * Default {@link RequestReply} implementation. Requests are published with the standard SmallRye emitter path on
 * the annotated channel; a lazily created ephemeral push consumer receives replies, matches them by correlation id and
 * completes or fails the outstanding call. Unmatched replies (including traffic from other requestor instances) are
 * acknowledged and dropped. The reply subscription is set up once, without blocking, by the first request; if it
 * fails or is reset, its reply consumer is deleted, the pending replies fail, and the next request sets it up again.
 * The reply consumer has an idle heartbeat, so a reply consumer the server removed (after a disconnect longer than its
 * inactive threshold) fails the reply subscription when its heartbeats are missed.
 */
@JBossLog
public class RequestReplyImpl<Req, Rep> extends MutinyEmitterImpl<Req> implements RequestReply<Req, Rep> {
    private static final Pattern INVALID_CONSUMER_NAME_CHARACTERS = Pattern.compile("[^A-Za-z0-9_-]");

    private final Instance<Client> clients;
    private final PublisherChannelConfiguration channelConfiguration;
    private final Map<String, PendingReply<Rep>> pendingReplies;

    /**
     * The set-up of the current reply subscription, shared by all requests until it fails or is reset; {@code null}
     * when there is none.
     */
    private final AtomicReference<Uni<ReplySubscription>> replySubscription = new AtomicReference<>();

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
        return Collections.unmodifiableMap(pendingReplies);
    }

    @Override
    public <M extends Message<? extends Req>> Uni<Message<Rep>> request(final M message) {
        final var timeout = timeout();
        // Each subscription is a new request with its own pending reply, so nothing is left behind when the returned
        // Uni is never subscribed to, and a retry publishes a fresh request
        return Uni.createFrom().deferred(() -> {
            final var pendingReply = PendingReply.<Rep> builder()
                    .correlationId(channelConfiguration.replyCorrelationIdHandler().generate())
                    .createdAt(Instant.now()).future(new CompletableFuture<>()).build();
            pendingReplies.put(pendingReply.correlationId(), pendingReply);
            return replySubscription()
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
        // A copy, so that the caller's headers stay unchanged and every request gets its own correlation id
        final var headers = PublishHeaders.of();
        message.getMetadata(PublishHeaders.class).ifPresent(headers::putAll);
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
        final var timeout = channelConfiguration.replyTimeout().orElseThrow();
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException(
                    "reply.timeout must be a positive number of milliseconds for channel '" + channelConfiguration.name()
                            + "'");
        }
        return timeout;
    }

    private Duration inactiveThreshold() {
        final var inactiveThreshold = channelConfiguration.replyInactiveThreshold().orElseThrow();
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
     * A reply that cannot be deserialized (or whose payload type cannot be resolved) fails the request it answers right
     * away, instead of leaving it to time out, and is terminated.
     */
    private void onUndeliverableReply(
            final io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<byte[]> message,
            final Throwable failure) {
        final Optional<String> correlationId = message.getMetadata(MessageHeaders.class)
                .flatMap(MessageHeaders::correlationId)
                .flatMap(id -> channelConfiguration.replyCorrelationIdHandler().parse(id));
        log.warnf(failure, "Failed to read reply with correlation id '%s' on channel '%s': %s",
                correlationId.orElse("?"), channelConfiguration.name(), failure.getMessage());
        correlationId.map(pendingReplies::get).filter(pending -> !pending.done())
                .ifPresent(pending -> pending.fail(new IllegalStateException(String.format(
                        "The reply to request '%s' on channel '%s' cannot be read: %s", correlationId.get(),
                        channelConfiguration.name(), failure.getMessage()), failure)));
        message.term(failure).whenComplete((ignored, termFailure) -> {
            if (termFailure != null) {
                log.debugf(termFailure, "Failed to terminate unreadable reply");
            }
        });
    }

    /**
     * @return the current reply subscription, set up by the first caller; concurrent callers share one set-up
     */
    private Uni<ReplySubscription> replySubscription() {
        return Uni.createFrom().deferred(() -> {
            final var current = replySubscription.get();
            if (current != null) {
                return current;
            }
            final var setup = new AtomicReference<Uni<ReplySubscription>>();
            setup.set(startReplySubscription(setup).memoize().indefinitely());
            if (replySubscription.compareAndSet(null, setup.get())) {
                return setup.get();
            }
            // another request started a set-up first (the unused one was never subscribed, so it did nothing)
            return replySubscription();
        });
    }

    private Uni<ReplySubscription> startReplySubscription(final AtomicReference<Uni<ReplySubscription>> setup) {
        return Uni.createFrom().item(Unchecked.supplier(this::client))
                .chain(client -> addConsumer(client)
                        .chain(consumer -> subscribe(client, consumer, setup)
                                .onFailure().invoke(failure -> deleteConsumer(client, consumer))))
                .onFailure().invoke(failure -> replySubscription.compareAndSet(setup.get(), null));
    }

    private Uni<ReplySubscription> subscribe(final Client client, final Consumer consumer,
            final AtomicReference<Uni<ReplySubscription>> setup) {
        return Uni.createFrom().item(Unchecked.supplier(() -> {
            log.debugf("Starting reply subscription of consumer '%s' for channel '%s'", consumer.name(),
                    channelConfiguration.name());
            final var cancellable = client.<Rep> subscribeFailingOnMissedHeartbeats(channelConfiguration.stream(),
                    consumer.name(), this::onUndeliverableReply)
                    .map(Messages::incoming)
                    .subscribe().with(this::onReply, failure -> onSubscriptionFailure(setup.get(), failure));
            return new ReplySubscription(client, consumer, cancellable);
        }));
    }

    private Uni<Consumer> addConsumer(Client client) {
        final var consumerName = "rr-reply-" + INVALID_CONSUMER_NAME_CHARACTERS.matcher(channelConfiguration.name())
                .replaceAll("_") + "-" + UUID.randomUUID();
        final var deliverSubject = "_js_reply." + consumerName;
        final var configuration = new ConsumerConfiguration(consumerName, replySubject(), deliverSubject,
                Optional.of(inactiveThreshold()), channelConfiguration.replyIdleHeartbeat());
        return client.consumerManagement(channelConfiguration.stream()).addIfAbsent(configuration)
                .onItem().invoke(consumer -> log.debugf("Created reply consumer '%s' for channel '%s'", consumer.name(),
                        channelConfiguration.name()));
    }

    private void onSubscriptionFailure(final Uni<ReplySubscription> setup, final Throwable failure) {
        log.warnf(failure,
                "JetStream request/reply reply consumer for channel '%s' failed; it will restart on the next request",
                channelConfiguration.name());
        reset(setup, failure);
    }

    /**
     * Resets the reply subscription: cancels it, deletes its reply consumer and fails the pending replies. The next
     * request sets up a new reply subscription.
     */
    void reset() {
        reset(replySubscription.get(), new IllegalStateException(
                String.format("The reply subscription of channel '%s' was reset", channelConfiguration.name())));
    }

    private void reset(final Uni<ReplySubscription> setup, final Throwable cause) {
        // only the current set-up is reset: a failure of a reply subscription that was already replaced is ignored
        if (setup == null || !replySubscription.compareAndSet(setup, null)) {
            return;
        }
        // the set-up may still be in progress; it is closed as soon as it completes
        setup.subscribe().with(this::close, failure -> log.debugf(failure,
                "Reply subscription of channel '%s' was never started", channelConfiguration.name()));
        pendingReplies.values().forEach(pendingReply -> pendingReply.fail(cause));
    }

    private void close(final ReplySubscription subscription) {
        try {
            subscription.cancellable().cancel();
        } catch (RuntimeException e) {
            log.debugf(e, "Failed to cancel reply subscription of channel '%s'", channelConfiguration.name());
        }
        deleteConsumer(subscription.client(), subscription.consumer());
    }

    private void deleteConsumer(final Client client, final Consumer consumer) {
        client.consumerManagement(channelConfiguration.stream()).delete(consumer.name())
                .subscribe().with(
                        ignored -> log.debugf("Deleted reply consumer '%s' for channel '%s'", consumer.name(),
                                channelConfiguration.name()),
                        failure -> log.warnf(failure, "Failed to delete reply consumer '%s' for channel '%s'",
                                consumer.name(), channelConfiguration.name()));
    }

    private Client client() {
        return Datasources.client(clients, channelConfiguration.datasource().orElse(DEFAULT_DATASOURCE));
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
