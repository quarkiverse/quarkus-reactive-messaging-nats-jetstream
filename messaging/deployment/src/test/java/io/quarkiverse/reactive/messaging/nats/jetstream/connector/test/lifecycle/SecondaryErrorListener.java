package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.lifecycle;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;

import io.nats.client.Connection;
import io.nats.client.ErrorListener;
import io.smallrye.common.annotation.Identifier;

/**
 * The application's error listener for the {@code secondary} datasource, recording the exceptions it receives.
 */
@ApplicationScoped
@Identifier("secondary")
public class SecondaryErrorListener implements ErrorListener {
    private final List<Exception> exceptions = new CopyOnWriteArrayList<>();

    @Override
    public void exceptionOccurred(Connection conn, Exception exp) {
        exceptions.add(exp);
    }

    public List<Exception> exceptions() {
        return exceptions;
    }
}
