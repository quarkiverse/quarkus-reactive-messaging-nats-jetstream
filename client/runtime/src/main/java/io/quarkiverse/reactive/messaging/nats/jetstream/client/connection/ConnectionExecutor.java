package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.NonNull;

/**
 * The executor service that runs the machinery inside a jnats connection: the socket reader and writer loops, the
 * inbox dispatcher, callbacks and connection attempts. Each
 * {@link io.quarkiverse.reactive.messaging.nats.jetstream.client.Client}
 * hands its {@link NativeConnection} one of these, through {@code Options.executor}, instead of the
 * {@link java.util.concurrent.ExecutorService} bean that Quarkus injects. The reason is that the reader and writer loops
 * run for the whole life of the client: on the application-wide pool they are still running when Quarkus shuts that pool
 * down early in the shutdown sequence, which keeps the pool from terminating before
 * {@link io.quarkiverse.reactive.messaging.nats.jetstream.client.Client#close} had a chance to close the connection. Tasks
 * run on a cached thread pool, the way jnats creates its own executor when none is configured (a thread per task
 * rather than {@code Executors.newThreadPerTaskExecutor}, which needs Java 21), and the threads are daemon
 * threads, so they never prevent JVM exit either.
 */
public final class ConnectionExecutor implements AutoCloseable {
    private static final AtomicInteger POOL_NUMBER = new AtomicInteger();

    private final ExecutorService executor;

    private ConnectionExecutor(@NonNull ExecutorService executor) {
        this.executor = executor;
    }

    public static @NonNull ConnectionExecutor of() {
        final var prefix = "nats-connection-" + POOL_NUMBER.incrementAndGet();
        return new ConnectionExecutor(Executors.newCachedThreadPool(threadFactory(prefix)));
    }

    public @NonNull ExecutorService executorService() {
        return executor;
    }

    /**
     * Stops the connection loops. Call this after closing the connection, so the reader and writer have already
     * delivered their last message.
     */
    @Override
    public void close() {
        executor.shutdown();
        executor.shutdownNow();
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
