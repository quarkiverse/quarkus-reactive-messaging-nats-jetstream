package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.NonNull;

import lombok.extern.jbosslog.JBossLog;

/**
 * The executor service that runs the machinery inside a jnats connection: the socket reader and writer loops, the
 * inbox dispatcher, callbacks and connection attempts. Each
 * {@link io.quarkiverse.reactive.messaging.nats.jetstream.client.Client}
 * hands its {@link NativeConnection} one of these, through {@code Options.executor}, instead of the
 * {@link java.util.concurrent.ExecutorService} bean that Quarkus injects. The reason is that the reader and writer loops
 * run for the whole life of the client: on the application-wide pool they are still running when Quarkus shuts that pool
 * down early in the shutdown sequence, which keeps the pool from terminating before
 * {@link io.quarkiverse.reactive.messaging.nats.jetstream.client.Client#close} had a chance to close the connection. Tasks
 * get their own thread, the way jnats creates its own executor when none is configured, and the threads are daemon
 * threads, so they never prevent JVM exit either.
 */
@JBossLog
public final class ConnectionExecutor implements AutoCloseable {
    private static final AtomicInteger POOL_NUMBER = new AtomicInteger();
    private static final Duration TERMINATION_TIMEOUT = Duration.ofSeconds(5);

    private final ExecutorService executor;

    private ConnectionExecutor(@NonNull ExecutorService executor) {
        this.executor = executor;
    }

    public static @NonNull ConnectionExecutor of() {
        final var prefix = "nats-connection-" + POOL_NUMBER.incrementAndGet();
        return new ConnectionExecutor(Executors.newThreadPerTaskExecutor(threadFactory(prefix)));
    }

    public @NonNull ExecutorService executorService() {
        return executor;
    }

    /**
     * Stops the connection loops. Call this after closing the connection, so the reader and writer have already
     * delivered their last message. Tasks still running get a few seconds to finish before they are interrupted.
     */
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(TERMINATION_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                log.warnf("Connection executor did not terminate within %s, interrupting running tasks",
                        TERMINATION_TIMEOUT);
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static @NonNull ThreadFactory threadFactory(@NonNull String prefix) {
        final var threadNumber = new AtomicInteger();
        return runnable -> {
            final var thread = new Thread(runnable, prefix + "-thread-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
