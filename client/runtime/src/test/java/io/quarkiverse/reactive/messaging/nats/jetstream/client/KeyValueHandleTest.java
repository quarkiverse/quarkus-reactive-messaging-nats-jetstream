package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.nats.client.JetStreamManagement;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.KeyValueException;

/**
 * Creating a jnats key-value handle requests the stream info of the bucket, so {@link KeyValueImpl} creates it once and
 * reuses it for every operation.
 */
class KeyValueHandleTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final ExecutorService eventLoop = Executors.newSingleThreadExecutor();
    private final AtomicInteger handlesCreated = new AtomicInteger();
    private final AtomicBoolean bucketExists = new AtomicBoolean(true);
    private final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
        eventLoop.shutdownNow();
    }

    @Test
    void handleIsCreatedOnceAcrossOperations() {
        final var keyValue = new KeyValueImpl("bucket", connection(), context());

        keyValue.put("key", new byte[] { 1 }).await().atMost(TIMEOUT);
        keyValue.create("other", new byte[] { 2 }).await().atMost(TIMEOUT);
        keyValue.get("key").await().atMost(TIMEOUT);
        keyValue.delete("key").await().atMost(TIMEOUT);
        keyValue.keys().collect().asList().await().atMost(TIMEOUT);

        assertThat(handlesCreated).hasValue(1);
    }

    @Test
    void putReadsTheEntryBackWithTheSameHandle() {
        new KeyValueImpl("bucket", connection(), context()).put("key", new byte[] { 1 }).await().atMost(TIMEOUT);

        assertThat(handlesCreated).hasValue(1);
        assertThat(calls.get("put")).hasValue(1);
        assertThat(calls.get("get")).hasValue(1);
    }

    @Test
    void failedHandleCreationIsNotCached() {
        final var keyValue = new KeyValueImpl("bucket", connection(), context());
        bucketExists.set(false);

        assertThatThrownBy(() -> keyValue.get("key").await().atMost(TIMEOUT)).isInstanceOf(KeyValueException.class);

        bucketExists.set(true);
        keyValue.get("key").await().atMost(TIMEOUT);
        assertThat(handlesCreated).hasValue(2);
    }

    private Context context() {
        return new Context() {
            @Override
            public @NonNull ExecutorService threadPool() {
                return pool;
            }

            @Override
            public void runOnContext(@NonNull Runnable action) {
                eventLoop.execute(action);
            }

            @Override
            public @NonNull Function<Supplier<Void>, CompletionStage<Void>> runOnContext(@NonNull Metadata metadata) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private NativeConnection connection() {
        final var nativeKeyValue = proxy(io.nats.client.KeyValue.class, (name, args) -> {
            calls.computeIfAbsent(name, ignored -> new AtomicInteger()).incrementAndGet();
            return switch (name) {
                case "put", "create" -> 1L;
                case "keys" -> List.of("key");
                case "get", "delete" -> null;
                default -> throw new UnsupportedOperationException(name);
            };
        });
        final var jetStreamManagement = proxy(JetStreamManagement.class, (name, args) -> {
            if (!name.equals("keyValue")) {
                throw new UnsupportedOperationException(name);
            }
            handlesCreated.incrementAndGet();
            if (!bucketExists.get()) {
                throw new IOException("bucket not found");
            }
            return nativeKeyValue;
        });
        return proxy(NativeConnection.class, (name, args) -> switch (name) {
            case "jetStreamManagement" -> jetStreamManagement;
            default -> throw new UnsupportedOperationException(name);
        });
    }

    interface Handler {
        Object handle(String method, Object[] args) throws Exception;
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> type.getSimpleName();
                };
            }
            return handler.handle(method.getName(), args);
        });
    }
}
