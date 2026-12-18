package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata;

/**
 * Represents an execution context that facilitates task execution through the client's thread pool
 * or other execution mechanisms. Implementations of this
 * interface define how tasks are scheduled and run, enabling integration with
 * various concurrency and reactive programming models.
 */
public interface Context {

    /**
     * Provides the thread pool owned by the client, configured with {@code quarkus.messaging.nats.thread-pool.*}.
     * The blocking calls of the client (publishing, fetching and managing streams, consumers, key-value and object
     * stores) run on it.
     *
     * @return a non-null instance of {@link ExecutorService} backed by the client's thread pool
     */
    @NonNull
    ExecutorService threadPool();

    /**
     * Schedules the provided action to be executed on the current context. This method ensures
     * that the execution of the action occurs within the thread or execution context
     * associated with the caller or the framework.
     *
     * @param action the {@link Runnable} task to be executed, must not be null
     */
    void runOnContext(@NonNull Runnable action);

    /**
     * Provides a function that schedules a {@link Supplier} task to execute within a specific reactive context
     * as defined by the provided metadata. The returned function ensures that the supplied action runs in
     * compliance with the context's execution policies and environment.
     *
     * @param metadata the context-specific metadata that defines execution parameters; must not be null
     * @return a non-null {@link Function} that accepts a {@link Supplier<Void>} and returns a {@link CompletionStage<Void>}
     *         representing the asynchronous execution of the supplied task
     */
    @NonNull
    Function<Supplier<Void>, CompletionStage<Void>> runOnContext(@NonNull Metadata metadata);

    /**
     * Provides a function that runs a blocking {@link Supplier} task on the {@link #threadPool() thread pool} of the
     * client. The default implementation completes the returned stage on the pool thread that ran the task (or fails it
     * when the pool rejects the task); implementations bound to a Vert.x context, such as the client's, complete it on
     * the context of the given metadata instead, as {@link #runOnContext(Metadata)} does.
     *
     * @param metadata the context-specific metadata that defines execution parameters; must not be null
     * @return a non-null {@link Function} that accepts a {@link Supplier<Void>} and returns a {@link CompletionStage<Void>}
     *         completed when the supplied task has run
     */
    default @NonNull Function<Supplier<Void>, CompletionStage<Void>> runBlocking(@NonNull Metadata metadata) {
        return action -> {
            try {
                return CompletableFuture.supplyAsync(action, threadPool());
            } catch (RuntimeException e) {
                return CompletableFuture.failedFuture(e);
            }
        };
    }

    /**
     * Gives a received message its own context to be processed on, unless it already has one, so that state
     * attached to that context while receiving it (such as the tracing span) is visible while processing it.
     * Contexts that do not support this return the message unchanged.
     *
     * @param message the received message; must not be null
     * @return the message with its own processing context
     */
    default <T> @NonNull Message<T> withProcessingContext(@NonNull Message<T> message) {
        return message;
    }
}
