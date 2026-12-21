package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.nats.client.JetStreamManagement;
import io.nats.client.KeyValueManagement;
import io.nats.client.ObjectStoreManagement;
import io.nats.client.api.StreamConfiguration;
import io.nats.client.api.StreamInfo;
import io.nats.client.support.JsonParser;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.connection.NativeConnection;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.KeyValueConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.ObjectStoreConfiguration;

/**
 * The blocking NATS calls of the management operations must run on the client thread pool, never on the context
 * (the Vert.x event loop) the result is emitted on.
 */
class ManagementThreadingTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String POOL = "client-pool";
    private static final String CONTEXT = "event-loop";

    private final ExecutorService pool = Executors.newSingleThreadExecutor(runnable -> new Thread(runnable, POOL));
    private final ExecutorService eventLoop = Executors
            .newSingleThreadExecutor(runnable -> new Thread(runnable, CONTEXT));
    private final Map<String, String> threads = new ConcurrentHashMap<>();

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
        eventLoop.shutdownNow();
    }

    @Test
    void addSubjectUpdatesStreamOnThreadPool() {
        new StreamManagementImpl(connection(), context()).addSubject("test", "added").await().atMost(TIMEOUT);

        assertThat(threads).containsEntry("updateStream", POOL);
    }

    @Test
    void removeSubjectUpdatesStreamOnThreadPool() {
        new StreamManagementImpl(connection(), context()).removeSubject("test", "data").await().atMost(TIMEOUT);

        assertThat(threads).containsEntry("updateStream", POOL);
    }

    @Test
    void addSubjectAlreadyConfiguredDoesNotUpdateStream() {
        new StreamManagementImpl(connection(), context()).addSubject("test", "data").await().atMost(TIMEOUT);

        assertThat(threads).containsKey("getStreamInfo").doesNotContainKey("updateStream");
    }

    @Test
    void keyValueAddIfAbsentCreatesBucketOnThreadPool() {
        new KeyValueManagementImpl(connection(), context())
                .addIfAbsent(
                        KeyValueConfiguration.of(io.nats.client.api.KeyValueConfiguration.builder().name("bucket").build()))
                .await().atMost(TIMEOUT);

        assertThat(threads).containsEntry("KeyValueManagement.create", POOL);
    }

    @Test
    void objectStoreAddIfAbsentCreatesBucketOnThreadPool() {
        new ObjectStoreManagementImpl(connection(), context())
                .addIfAbsent(ObjectStoreConfiguration
                        .of(io.nats.client.api.ObjectStoreConfiguration.builder().name("bucket").build()))
                .await().atMost(TIMEOUT);

        assertThat(threads).containsEntry("ObjectStoreManagement.create", POOL);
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
        final var keyValueManagement = proxy(KeyValueManagement.class, (name, args) -> switch (name) {
            case "getBucketNames" -> List.of();
            case "create" -> {
                threads.put("KeyValueManagement.create", Thread.currentThread().getName());
                yield null;
            }
            default -> throw new UnsupportedOperationException(name);
        });
        final var objectStoreManagement = proxy(ObjectStoreManagement.class, (name, args) -> switch (name) {
            case "getBucketNames" -> List.of();
            case "create" -> {
                threads.put("ObjectStoreManagement.create", Thread.currentThread().getName());
                yield null;
            }
            default -> throw new UnsupportedOperationException(name);
        });
        final var jetStreamManagement = proxy(JetStreamManagement.class, (name, args) -> {
            switch (name) {
                case "keyValueManagement":
                    return keyValueManagement;
                case "objectStoreManagement":
                    return objectStoreManagement;
                case "getStreamInfo":
                    threads.put(name, Thread.currentThread().getName());
                    return streamInfo(List.of("data"));
                case "updateStream":
                    threads.put(name, Thread.currentThread().getName());
                    return streamInfo(((StreamConfiguration) args[0]).getSubjects());
                default:
                    throw new UnsupportedOperationException(name);
            }
        });
        return proxy(NativeConnection.class, (name, args) -> switch (name) {
            case "jetStreamManagement" -> jetStreamManagement;
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private static StreamInfo streamInfo(List<String> subjects) {
        final var subjectsJson = String.join(",", subjects.stream().map(subject -> "\"" + subject + "\"").toList());
        return new StreamInfo(JsonParser.parseUnchecked("""
                {"config":{"name":"test","subjects":[%s],"storage":"memory"},
                 "created":"2024-01-01T00:00:00Z",
                 "state":{"messages":0,"bytes":0,"first_seq":0,"last_seq":0,"consumer_count":0}}
                """.formatted(subjectsJson)));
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
