package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;
import java.util.Collection;
import java.util.List;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.ConnectionExecutor;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.HeartbeatAlarms;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.tracing.TracerFactory;
import io.vertx.core.internal.VertxInternal;
import io.vertx.mutiny.core.Vertx;

public class VertxClientFactory extends AbstractClientFactory {
    private final Vertx vertx;
    private final TracerFactory tracerFactory;
    private final PayloadTypes payloadTypes;

    /**
     * Creates a factory of clients that honour the payload type header of received messages only for JDK value and
     * collection types.
     */
    public VertxClientFactory(@NonNull Vertx vertx, @NonNull TracerFactory tracerFactory) {
        this(vertx, tracerFactory, List.of());
    }

    /**
     * Creates a factory of clients that honour the payload type header of received messages for JDK value and
     * collection types and for the given class names and package wildcards ({@code com.acme.*}).
     */
    public VertxClientFactory(@NonNull Vertx vertx, @NonNull TracerFactory tracerFactory,
            @NonNull Collection<String> allowedPayloadTypes) {
        this.vertx = vertx;
        this.tracerFactory = tracerFactory;
        this.payloadTypes = PayloadTypes.of(allowedPayloadTypes);
    }

    @Override
    @NonNull
    Client create(@NonNull final NativeConnection connection,
            @NonNull final ClientThreadPool threadPool,
            @NonNull Serializer serializer,
            @NonNull final ConnectionExecutor connectionExecutor,
            @NonNull final HeartbeatAlarms heartbeatAlarms,
            @NonNull Duration drainTimeout) {
        return new ClientImpl(
                connection,
                new VertxContext(newContext(), threadPool.executorService()),
                threadPool,
                connectionExecutor,
                heartbeatAlarms,
                tracerFactory,
                serializer,
                payloadTypes,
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
