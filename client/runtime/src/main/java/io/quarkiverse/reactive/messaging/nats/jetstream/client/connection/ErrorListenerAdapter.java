package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

import io.nats.client.Connection;
import io.nats.client.Consumer;
import io.nats.client.JetStreamSubscription;
import io.nats.client.Message;
import io.nats.client.Subscription;
import io.nats.client.support.Status;
import lombok.RequiredArgsConstructor;

/**
 * Forwards every error to an {@link io.nats.client.ErrorListener}, such as an application's error listener bean.
 */
@RequiredArgsConstructor
class ErrorListenerAdapter implements ErrorListener {
    private final io.nats.client.ErrorListener delegate;

    @Override
    public void errorOccurred(Connection conn, String error) {
        delegate.errorOccurred(conn, error);
    }

    @Override
    public void exceptionOccurred(Connection conn, Exception exp) {
        delegate.exceptionOccurred(conn, exp);
    }

    @Override
    public void slowConsumerDetected(Connection conn, Consumer consumer) {
        delegate.slowConsumerDetected(conn, consumer);
    }

    @Override
    public void messageDiscarded(Connection conn, Message msg) {
        delegate.messageDiscarded(conn, msg);
    }

    @Override
    public void heartbeatAlarm(Connection conn, JetStreamSubscription sub, long lastStreamSequence,
            long lastConsumerSequence) {
        delegate.heartbeatAlarm(conn, sub, lastStreamSequence, lastConsumerSequence);
    }

    @Override
    public void unhandledStatus(Connection conn, JetStreamSubscription sub, Status status) {
        delegate.unhandledStatus(conn, sub, status);
    }

    @Override
    public void pullStatusWarning(Connection conn, JetStreamSubscription sub, Status status) {
        delegate.pullStatusWarning(conn, sub, status);
    }

    @Override
    public void pullStatusError(Connection conn, JetStreamSubscription sub, Status status) {
        delegate.pullStatusError(conn, sub, status);
    }

    @Override
    public void flowControlProcessed(Connection conn, JetStreamSubscription sub, String subject,
            FlowControlSource source) {
        delegate.flowControlProcessed(conn, sub, subject, source);
    }

    @Override
    public void socketWriteTimeout(Connection conn) {
        delegate.socketWriteTimeout(conn);
    }

    @Override
    public void serverRejected(Connection conn, String server, String reason) {
        delegate.serverRejected(conn, server, reason);
    }

    @Override
    public void discoveredServerSkipped(Connection conn, String server, String reason) {
        delegate.discoveredServerSkipped(conn, server, reason);
    }

    @Override
    public String supplyMessage(String label, Connection conn, Consumer consumer, Subscription sub, Object... pairs) {
        return delegate.supplyMessage(label, conn, consumer, sub, pairs);
    }
}
