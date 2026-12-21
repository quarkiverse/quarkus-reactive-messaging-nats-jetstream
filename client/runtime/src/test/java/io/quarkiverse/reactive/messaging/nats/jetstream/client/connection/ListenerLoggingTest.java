package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.nats.client.Connection;

class ListenerLoggingTest {
    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };
    private final List<Logger> loggers = List.of(Logger.getLogger(ConnectionListenerImpl.class.getName()),
            Logger.getLogger(ErrorListenerImpl.class.getName()));

    @BeforeEach
    void captureLogs() {
        loggers.forEach(logger -> {
            logger.setLevel(Level.ALL);
            logger.addHandler(handler);
        });
    }

    @AfterEach
    void releaseLogs() {
        loggers.forEach(logger -> {
            logger.removeHandler(handler);
            logger.setLevel(null);
        });
    }

    @Test
    void connectionEventIsLoggedOnce() {
        ConnectionListener.of().connectionEvent(connection(), io.nats.client.ConnectionListener.Events.DISCONNECTED,
                1L, "nats://localhost:4222");

        assertThat(records).hasSize(1);
        assertThat(records.getFirst().getMessage()).contains("disconnected");
    }

    @Test
    void exceptionIsLoggedAsWarningWithTheException() {
        final var exception = new IOException("boom");

        ErrorListener.of().exceptionOccurred(connection(), exception);

        assertThat(records).hasSize(1);
        assertThat(records.getFirst().getLevel()).isEqualTo(Level.WARNING);
        assertThat(records.getFirst().getThrown()).isSameAs(exception);
    }

    @Test
    void pullStatusErrorIsLoggedAsWarning() {
        ErrorListener.of().pullStatusError(connection(), null, new io.nats.client.support.Status(409, "Consumer Deleted"));

        assertThat(records).hasSize(1);
        assertThat(records.getFirst().getLevel()).isEqualTo(Level.WARNING);
    }

    private static Connection connection() {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] { Connection.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getServers" -> List.of("nats://localhost:4222");
                    case "getConnectedUrl" -> "nats://localhost:4222";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
