package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.microprofile.reactive.messaging.Message;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Subjects;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Headers;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.MessageHeaders;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.api.Stream;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.PublisherChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.message.Messages;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.subscription.Cancellable;
import io.smallrye.mutiny.unchecked.Unchecked;
import io.smallrye.reactive.messaging.providers.helpers.MultiUtils;
import lombok.extern.jbosslog.JBossLog;

@JBossLog
public class MessageSubscriberProcessor<T> implements MessageProcessor {
    private static final int PREFETCH = 256;

    private final PublisherChannelConfiguration channelConfiguration;

    private final AtomicReference<Health> health;
    private final AtomicReference<Cancellable> verification;
    private final Client client;

    private volatile boolean stopped;
    private volatile boolean verified;
    private volatile boolean publishFailed;

    public MessageSubscriberProcessor(@NonNull final PublisherChannelConfiguration channelConfiguration,
            @NonNull Client client) {
        this.channelConfiguration = channelConfiguration;
        this.client = client;
        this.health = new AtomicReference<>(new Health(false, "Subscriber processor inactive"));
        this.verification = new AtomicReference<>();
        this.stopped = false;
        this.verified = false;
        this.publishFailed = false;
    }

    public Flow.Subscriber<Message<T>> subscriber() {
        return MultiUtils.via(this::subscribe);
    }

    private Multi<Message<T>> subscribe(Multi<Message<T>> subscription) {
        // Failures are handled per message: a failed publish must not terminate the stream, because the upstream
        // processor cannot be re-subscribed once cancelled and would silently drop every subsequent message.
        // Prefetching as many messages as were in flight before max-inflight existed keeps senders (e.g. an emitter
        // with a bounded buffer) from overflowing while the messages wait for their turn to be published. The prefetch
        // is bounded: more messages are requested only as queued ones are taken, so upstream stays backpressured. The
        // queue is drained on the thread that delivers or requests, without switching threads
        final var messages = subscription.onSubscription().invoke(() -> verify())
                .emitOn(Runnable::run, PREFETCH)
                .onItem();
        final var maxInflight = channelConfiguration.maxInflight();
        // With one message in flight, each message is stored before the next is published, keeping the send order
        final var published = maxInflight == 1
                ? messages.transformToUniAndConcatenate(this::process)
                : messages.transformToUni(this::process).merge(maxInflight);
        return published.onTermination().invoke(this::cancelVerification);
    }

    private Uni<Message<T>> process(Message<T> message) {
        if (stopped) {
            // Once stopped, a late message must not initiate a new publish, and its sender must not wait forever
            return Uni.createFrom().completionStage(() -> message.nack(new IllegalStateException(
                    "Channel " + channelConfiguration.name() + " is stopped")))
                    .onItemOrFailure().transform((ignored, failure) -> null);
        }
        return publish(message)
                .onItem().invoke(() -> {
                    publishFailed = false;
                    // Until the stream and subject are verified, a successful publish must not report the channel ready
                    if (verified) {
                        health.set(new Health(true,
                                "Subscriber processor active for channel: " + channelConfiguration.name()));
                    }
                })
                .onFailure().invoke(throwable -> {
                    // The client has already logged the failure and nacked the message
                    log.debugf(throwable, "Failed to publish message on channel: %s", channelConfiguration.name());
                    publishFailed = true;
                    health.set(new Health(false,
                            "Subscriber processor error for channel: " + channelConfiguration.name()
                                    + " with message: " + throwable.getMessage()));
                    if (!stopped) {
                        recover();
                    }
                })
                .onFailure().recoverWithNull();
    }

    @Override
    public @NonNull ChannelConfiguration channelConfiguration() {
        return channelConfiguration;
    }

    @Override
    public @NonNull Health health() {
        return health.get();
    }

    @Override
    public @NonNull Health readiness() {
        return Health.readiness(channelConfiguration.name(), client.connectionStatus(), health());
    }

    @Override
    public @NonNull Health liveness() {
        return Health.liveness(channelConfiguration.name(), client.connectionStatus(), stopped);
    }

    void stop() {
        this.stopped = true;
        cancelVerification();
    }

    /**
     * Reports the processor ready once the stream and subject of the channel are verified, retrying until they are,
     * unless a publish failed in the meantime. This only drives the health status, so messages are published (and fail)
     * exactly as without it. Replaces any verification still in progress.
     */
    private void verify() {
        verify(false);
    }

    /**
     * After a failed publish, the processor stays not ready until a publish succeeds again. Without traffic no publish
     * would restore it, so the stream and subject are verified once: when they are missing, the failure is explained by
     * them, and the processor is reported ready again as soon as they are back. When they exist, the failure had
     * another cause (for example a full stream that discards new messages), which only a successful publish shows is
     * gone. Replaces any verification still in progress.
     */
    private void recover() {
        replaceVerification(null);
        final var cancellable = verifyStreamAndSubject()
                .subscribe().with(
                        stream -> log.debugf("Channel %s stays not ready until a publish succeeds",
                                channelConfiguration.name()),
                        failure -> {
                            if (!stopped) {
                                verify(true);
                            }
                        });
        // the check may have completed already (and started a verification, which must not be replaced)
        verification.compareAndSet(null, cancellable);
    }

    /**
     * @param recovering whether the stream or subject was found missing after a failed publish, so finding them again
     *        reports the processor ready even though the last publish failed
     */
    private void verify(boolean recovering) {
        final var cancellable = verifyStreamAndSubject()
                .onFailure().invoke(failure -> health.set(new Health(false,
                        "Subscriber processor not ready for channel: " + channelConfiguration.name() + " with message: "
                                + failure.getMessage())))
                .onFailure().retry().withBackOff(channelConfiguration.getRetryBackoff()).until(failure -> !stopped)
                .subscribe().with(
                        stream -> {
                            verified = true;
                            if (recovering || !publishFailed) {
                                publishFailed = false;
                                health.set(new Health(true,
                                        "Subscriber processor ready for channel: " + channelConfiguration.name()));
                            }
                        },
                        failure -> log.debugf(failure, "Stopped verifying channel: %s", channelConfiguration.name()));
        replaceVerification(cancellable);
    }

    private void replaceVerification(@Nullable Cancellable cancellable) {
        final var previous = verification.getAndSet(cancellable);
        if (previous != null) {
            previous.cancel();
        }
    }

    private void cancelVerification() {
        final var cancellable = verification.getAndSet(null);
        if (cancellable != null) {
            cancellable.cancel();
        }
    }

    /**
     * Verifies that the stream of the channel exists and that one of its subjects matches the subject of the
     * channel, so the channel is not reported ready before messages published to it can be stored.
     */
    private Uni<Stream> verifyStreamAndSubject() {
        return client.streamManagement().stream(channelConfiguration.stream())
                .onItem().ifNull().failWith(() -> new IllegalStateException(
                        String.format("Stream %s not found", channelConfiguration.stream())))
                .onItem().invoke(Unchecked.consumer(stream -> {
                    final var subjects = stream.configuration().subjects();
                    if (subjects.stream().noneMatch(pattern -> Subjects.covers(pattern, channelConfiguration.subject()))) {
                        throw new IllegalStateException(String.format("Subject %s not found on stream %s with subjects %s",
                                channelConfiguration.subject(), channelConfiguration.stream(), subjects));
                    }
                }));
    }

    /**
     * Publishes the message, failing when the client nacked it. The client reports a failed publish by nacking the
     * message and then completing successfully, so the nack is the only sign of the failure.
     */
    private Uni<Message<T>> publish(Message<T> message) {
        return Uni.createFrom().deferred(() -> {
            final var failure = new AtomicReference<Throwable>();
            final var tracked = message.withNackWithMetadata((reason, metadata) -> {
                failure.set(reason);
                return message.nack(reason, metadata);
            });
            return client.publish(outgoing(tracked), channelConfiguration.stream(), channelConfiguration.subject())
                    .onItem().transformToUni(published -> failure.get() == null
                            ? Uni.createFrom().item(message)
                            : Uni.createFrom().failure(failure.get()));
        });
    }

    /**
     * With {@code reply.route=false} the channel publishes to its own subject: the reply subject of a request the
     * message was produced from is dropped from a copy of the propagated incoming headers.
     */
    private io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message<T> outgoing(Message<T> message) {
        final var outgoing = Messages.outgoing(message);
        if (channelConfiguration.replyRoute()) {
            return outgoing;
        }
        return outgoing.getMetadata(MessageHeaders.class)
                .filter(headers -> headers.containsKey(Headers.MESSAGE_REPLY_SUBJECT_HEADER))
                .map(headers -> {
                    final var copy = (MessageHeaders) headers.clone();
                    copy.remove(Headers.MESSAGE_REPLY_SUBJECT_HEADER);
                    return outgoing.withMetadata(outgoing.getMetadata().with(copy));
                })
                .orElse(outgoing);
    }
}
