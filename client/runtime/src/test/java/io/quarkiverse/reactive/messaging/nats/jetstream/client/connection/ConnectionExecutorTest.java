package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class ConnectionExecutorTest {

    @Test
    void runsTasksOnDaemonThreads() throws Exception {
        try (final var connectionExecutor = ConnectionExecutor.of()) {
            final var thread = connectionExecutor.executorService().submit(Thread::currentThread).get(5, TimeUnit.SECONDS);

            assertThat(thread.isDaemon()).isTrue();
            assertThat(thread.getName()).matches("nats-connection-\\d+-thread-\\d+");
        }
    }

    @Test
    void closeInterruptsRunningTasks() throws Exception {
        final var connectionExecutor = ConnectionExecutor.of();
        final var running = new CountDownLatch(1);
        final var interrupted = new CountDownLatch(1);
        connectionExecutor.executorService().execute(() -> {
            running.countDown();
            try {
                // a latch that is never released, so the task stays blocked until the executor is closed
                new CountDownLatch(1).await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interrupted.countDown();
            }
        });

        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
        connectionExecutor.close();

        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
        // the interrupted task terminates the worker thread asynchronously, so wait for the executor to terminate
        assertThat(connectionExecutor.executorService().awaitTermination(5, TimeUnit.SECONDS)).isTrue();
    }
}
