package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ConnectionExecutor;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.vertx.core.internal.VertxInternal;
import io.vertx.mutiny.core.Vertx;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class VertxClientFactory extends AbstractClientFactory {
    private final Vertx vertx;
    private final TracerFactory tracerFactory;

    @Override
    @NonNull
    Client create(@NonNull final NativeConnection connection,
            @NonNull final ClientThreadPool threadPool,
            @NonNull Serializer serializer,
            @NonNull final ConnectionExecutor connectionExecutor,
            @NonNull Duration drainTimeout) {
        return new ClientImpl(
                connection,
                new VertxContext(newContext(), threadPool.executorService()),
                threadPool,
                connectionExecutor,
                tracerFactory,
                serializer,
                drainTimeout);
    }

    /**
     * Creates a new event loop context for the client, instead of taking the caller's: a client created while handling
     * a request would otherwise deliver every later result on that request's context, with its tracing and context
     * data.
     */
    private io.vertx.mutiny.core.@NonNull Context newContext() {
        return io.vertx.mutiny.core.Context.newInstance(((VertxInternal) vertx.getDelegate()).createEventLoopContext());
    }
}
