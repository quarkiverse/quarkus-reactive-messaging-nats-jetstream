package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.jboss.threads.EnhancedQueueExecutor;
import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ThreadPoolConfiguration;
import lombok.extern.jbosslog.JBossLog;

/**
 * The thread pool owned by a {@link Client}, shut down when the client is closed. Backed either by an
 * {@link EnhancedQueueExecutor}, which (unlike {@link java.util.concurrent.ThreadPoolExecutor}) starts new threads up
 * to the maximum size before queueing tasks, or by an executor starting a new virtual thread per task.
 */
@JBossLog
final class ClientThreadPool implements AutoCloseable {
    private static final AtomicInteger POOL_NUMBER = new AtomicInteger();

    private final TrackingExecutorService executor;
    private final Duration shutdownTimeout;

    private ClientThreadPool(@NonNull ExecutorService executor, @NonNull Duration shutdownTimeout) {
        this.executor = new TrackingExecutorService(executor);
        this.shutdownTimeout = shutdownTimeout;
    }

    static @NonNull ClientThreadPool of(@NonNull ThreadPoolConfiguration configuration) {
        final var prefix = "nats-client-" + POOL_NUMBER.incrementAndGet();
        if (configuration.virtualThreads()) {
            return new ClientThreadPool(
                    Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name(prefix + "-virtual-thread-", 1).factory()),
                    configuration.shutdownTimeout());
        }
        final var maxSize = configuration.maxSize().orElseGet(() -> 8 * Runtime.getRuntime().availableProcessors());
        if (configuration.coreSize() < 0 || maxSize < 1 || configuration.coreSize() > maxSize) {
            throw new IllegalArgumentException(String.format(
                    "Invalid thread pool size: core size %d must be between 0 and max size %d, and max size at least 1",
                    configuration.coreSize(), maxSize));
        }
        final var builder = new EnhancedQueueExecutor.Builder()
                .setCorePoolSize(configuration.coreSize())
                .setMaximumPoolSize(maxSize)
                .setKeepAliveTime(configuration.keepAlive())
                .setThreadFactory(threadFactory(prefix))
                .setRegisterMBean(false);
        configuration.queueSize().ifPresentOrElse(
                queueSize -> builder.setQueueLimited(true).setMaximumQueueSize(queueSize),
                () -> builder.setQueueLimited(false));
        return new ClientThreadPool(builder.build(), configuration.shutdownTimeout());
    }

    @NonNull
    ExecutorService executorService() {
        return executor;
    }

    /**
     * Waits, at most the given time, until no task is queued or running, without interrupting them. The pool keeps
     * accepting new tasks meanwhile, so that work started by the tasks in flight (such as acknowledging the messages a
     * fetch took) still runs.
     *
     * @return {@code true} if the pool became idle in time
     */
    boolean awaitIdle(@NonNull Duration timeout) {
        try {
            return executor.awaitIdle(timeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                log.warnf("Thread pool did not terminate within %s, interrupting running tasks", shutdownTimeout);
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Counts the tasks queued or running on the delegate, so that closing the client can wait for them without shutting
     * the pool down.
     */
    private static final class TrackingExecutorService extends AbstractExecutorService {
        private final ExecutorService delegate;
        private final Object idle = new Object();
        private int inFlight;

        private TrackingExecutorService(@NonNull ExecutorService delegate) {
            this.delegate = delegate;
        }

        @Override
        public void execute(@NonNull Runnable task) {
            synchronized (idle) {
                inFlight++;
            }
            try {
                delegate.execute(() -> {
                    try {
                        task.run();
                    } finally {
                        done();
                    }
                });
            } catch (RuntimeException e) {
                done();
                throw e;
            }
        }

        private void done() {
            synchronized (idle) {
                if (--inFlight == 0) {
                    idle.notifyAll();
                }
            }
        }

        boolean awaitIdle(@NonNull Duration timeout) throws InterruptedException {
            final var deadline = System.nanoTime() + timeout.toNanos();
            synchronized (idle) {
                while (inFlight > 0) {
                    final var remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        return false;
                    }
                    TimeUnit.NANOSECONDS.timedWait(idle, remaining);
                }
                return true;
            }
        }

        @Override
        public void shutdown() {
            delegate.shutdown();
        }

        @Override
        public @NonNull List<Runnable> shutdownNow() {
            return delegate.shutdownNow();
        }

        @Override
        public boolean isShutdown() {
            return delegate.isShutdown();
        }

        @Override
        public boolean isTerminated() {
            return delegate.isTerminated();
        }

        @Override
        public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) throws InterruptedException {
            return delegate.awaitTermination(timeout, unit);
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
