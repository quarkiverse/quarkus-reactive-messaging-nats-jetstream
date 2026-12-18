package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import jakarta.inject.Inject;

import org.jboss.logmanager.ExtLogRecord;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.nats.client.api.AckPolicy;
import io.nats.client.api.StorageType;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.ConsumerManagementException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer.configuration.ConsumerConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.api.KeyValueEntry;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.KeyValueConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration.ObjectStoreConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.StreamManagementException;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;
import io.quarkus.test.QuarkusExtensionTest;
import io.vertx.core.Vertx;

/**
 * Managing streams, consumers and buckets through the {@link Client}, verified against the Dev Services broker by
 * reading the resources back from the server.
 */
public class ResourceManagementTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(
                    () -> ShrinkWrap.create(JavaArchive.class).addClasses(Data.class, ClientConsumerConfiguration.class))
            .withConfigurationResource("application-client.properties")
            // a single event loop, so that a test can block it and show which calls depend on it
            .overrideConfigKey("quarkus.vertx.event-loops-pool-size", "1");

    @Inject
    Client client;

    @Inject
    Vertx vertx;

    private final List<String> warnings = new CopyOnWriteArrayList<>();
    private final Handler warningCollector = new Handler() {
        @Override
        public void publish(LogRecord record) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                warnings.add(record instanceof ExtLogRecord extLogRecord ? extLogRecord.getFormattedMessage()
                        : record.getMessage());
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void collectWarnings() {
        java.util.logging.Logger.getLogger("").addHandler(warningCollector);
    }

    @AfterEach
    void stopCollectingWarnings() {
        java.util.logging.Logger.getLogger("").removeHandler(warningCollector);
    }

    @Test
    void addingASubjectTheStreamAlreadyHasChangesNothing() throws Exception {
        final var stream = uniqueName("subjects");
        addStream(stream, stream + ".a", stream + ".b");

        client.streamManagement().addSubject(stream, stream + ".a").await().atMost(TIMEOUT);

        assertThat(serverStream(stream).getSubjects()).containsExactly(stream + ".a", stream + ".b");
    }

    @Test
    void subjectUpdatesRunOffTheEventLoop() throws Exception {
        final var stream = uniqueName("event-loop");
        addStream(stream, stream + ".a");

        whileTheEventLoopIsBlocked(() -> {
            client.streamManagement().addSubject(stream, stream + ".b").subscribe().with(ignored -> {
            }, ignored -> {
            });
            Awaitility.await().atMost(TIMEOUT)
                    .until(() -> serverStream(stream).getSubjects().contains(stream + ".b"));

            client.streamManagement().removeSubject(stream, stream + ".b").subscribe().with(ignored -> {
            }, ignored -> {
            });
            Awaitility.await().atMost(TIMEOUT)
                    .until(() -> !serverStream(stream).getSubjects().contains(stream + ".b"));
        });
    }

    @Test
    void pushSubscriptionsBindOffTheEventLoop() throws Exception {
        final var stream = uniqueName("push");
        final var consumer = uniqueName("push-consumer");
        addStream(stream, stream + ".a");
        jetStreamManagement().addOrUpdateConsumer(stream, io.nats.client.api.ConsumerConfiguration.builder()
                .name(consumer).durable(consumer).deliverSubject("_push." + consumer).ackPolicy(AckPolicy.Explicit).build());

        whileTheEventLoopIsBlocked(() -> {
            final var subscription = client.<String> subscribe(stream, consumer).subscribe().with(ignored -> {
            }, ignored -> {
            });
            try {
                Awaitility.await().atMost(TIMEOUT)
                        .until(() -> jetStreamManagement().getConsumerInfo(stream, consumer).isPushBound());
            } finally {
                subscription.cancel();
            }
        });
    }

    @Test
    void keyValuePutReturnsTheWrittenEntryWhenAnotherWriteFollows() throws Exception {
        final var bucket = uniqueName("kv-put");
        client.nativeConnection().keyValueManagement().create(io.nats.client.api.KeyValueConfiguration.builder()
                .name(bucket).maxHistoryPerKey(1).storageType(StorageType.Memory).build());
        final var nativeKeyValue = client.nativeConnection().keyValue(bucket);
        final var keyValue = client.keyValue(bucket);

        final var writing = new AtomicBoolean(true);
        final var writer = Thread.ofPlatform().start(() -> {
            while (writing.get()) {
                try {
                    nativeKeyValue.put("key", "other".getBytes(StandardCharsets.UTF_8));
                } catch (Exception e) {
                    return;
                }
            }
        });
        try {
            for (int i = 0; i < 200; i++) {
                final var value = "value-" + i;
                final KeyValueEntry entry = keyValue.put("key", value.getBytes(StandardCharsets.UTF_8)).await()
                        .atMost(TIMEOUT);
                assertThat(entry).as("entry of write %d", i).isNotNull();
                assertThat(entry.value().map(String::new)).hasValue(value);
                assertThat(entry.key()).isEqualTo("key");
                assertThat(entry.bucket()).isEqualTo(bucket);
                assertThat(entry.revision()).isGreaterThan(0L);
            }
        } finally {
            writing.set(false);
            writer.join();
        }
    }

    @Test
    void keyValueCreateReturnsTheWrittenEntry() throws Exception {
        final var bucket = uniqueName("kv-create");
        client.nativeConnection().keyValueManagement().create(io.nats.client.api.KeyValueConfiguration.builder()
                .name(bucket).maxHistoryPerKey(1).storageType(StorageType.Memory).build());
        final var keyValue = client.keyValue(bucket);

        final var entry = keyValue.create("key", "value".getBytes(StandardCharsets.UTF_8)).await().atMost(TIMEOUT);
        client.nativeConnection().keyValue(bucket).put("key", "other".getBytes(StandardCharsets.UTF_8));

        assertThat(entry.value().map(String::new)).hasValue("value");
        assertThat(entry.key()).isEqualTo("key");
        assertThat(entry.revision()).isEqualTo(1L);
        assertThat(entry.operation()).isEqualTo(io.nats.client.api.KeyValueOperation.PUT);
    }

    @Test
    void addIfAbsentCreatesMissingResourcesAndReturnsExistingOnes() throws Exception {
        final var stream = uniqueName("absent");
        final var configuration = StreamConfiguration.of(io.nats.client.api.StreamConfiguration.builder()
                .name(stream).subjects(stream + ".a").storageType(StorageType.Memory).build());

        final var created = client.streamManagement().addIfAbsent(configuration).await().atMost(TIMEOUT);
        final var existing = client.streamManagement().addIfAbsent(configuration).await().atMost(TIMEOUT);

        assertThat(created.configuration().name()).isEqualTo(stream);
        assertThat(existing.configuration().name()).isEqualTo(stream);
        assertThat(serverStream(stream).getSubjects()).containsExactly(stream + ".a");

        final var consumer = uniqueName("absent-consumer");
        final var consumerConfiguration = ConsumerConfiguration.of(io.nats.client.api.ConsumerConfiguration.builder()
                .name(consumer).durable(consumer).build());
        assertThat(client.consumerManagement(stream).consumer(consumer).await().atMost(TIMEOUT)).isNull();
        client.consumerManagement(stream).addIfAbsent(consumerConfiguration).await().atMost(TIMEOUT);
        client.consumerManagement(stream).addIfAbsent(consumerConfiguration).await().atMost(TIMEOUT);
        assertThat(jetStreamManagement().getConsumerInfo(stream, consumer).getName()).isEqualTo(consumer);

        final var keyValueBucket = uniqueName("absent-kv");
        final var keyValueConfiguration = KeyValueConfiguration.of(io.nats.client.api.KeyValueConfiguration.builder()
                .name(keyValueBucket).storageType(StorageType.Memory).build());
        client.keyValueManagement().addIfAbsent(keyValueConfiguration).await().atMost(TIMEOUT);
        client.keyValueManagement().addIfAbsent(keyValueConfiguration).await().atMost(TIMEOUT);
        assertThat(client.nativeConnection().keyValueManagement().getStatus(keyValueBucket).getBucketName())
                .isEqualTo(keyValueBucket);

        final var objectStoreBucket = uniqueName("absent-os");
        final var objectStoreConfiguration = ObjectStoreConfiguration.of(io.nats.client.api.ObjectStoreConfiguration
                .builder().name(objectStoreBucket).storageType(StorageType.Memory).build());
        client.objectStoreManagement().addIfAbsent(objectStoreConfiguration).await().atMost(TIMEOUT);
        client.objectStoreManagement().addIfAbsent(objectStoreConfiguration).await().atMost(TIMEOUT);
        assertThat(client.nativeConnection().objectStoreManagement().getStatus(objectStoreBucket).getBucketName())
                .isEqualTo(objectStoreBucket);

        assertThat(warnings).noneMatch(warning -> warning.contains(stream) || warning.contains(keyValueBucket)
                || warning.contains(objectStoreBucket));
    }

    @Test
    void addIfAbsentErrorsAreWrappedOnce() {
        final var configuration = ConsumerConfiguration.of(io.nats.client.api.ConsumerConfiguration.builder()
                .name("orphan").durable("orphan").build());

        assertThatThrownBy(() -> client.consumerManagement(uniqueName("missing-stream")).addIfAbsent(configuration)
                .await().atMost(TIMEOUT))
                .isInstanceOf(ConsumerManagementException.class)
                .cause().isNotInstanceOf(ConsumerManagementException.class);

        final var invalid = StreamConfiguration.of(io.nats.client.api.StreamConfiguration.builder()
                .name(uniqueName("invalid")).subjects("client-data").storageType(StorageType.Memory).build());
        assertThatThrownBy(() -> client.streamManagement().addIfAbsent(invalid).await().atMost(TIMEOUT))
                .isInstanceOf(StreamManagementException.class)
                .cause().isNotInstanceOf(StreamManagementException.class);
    }

    @Test
    void existingStreamThatDiffersFromItsConfigurationLogsAWarning() throws Exception {
        final var stream = uniqueName("drift");
        jetStreamManagement().addStream(io.nats.client.api.StreamConfiguration.builder().name(stream)
                .subjects(stream + ".a").storageType(StorageType.Memory).maxAge(Duration.ofHours(1)).build());

        client.streamManagement().addIfAbsent(StreamConfiguration.of(io.nats.client.api.StreamConfiguration.builder()
                .name(stream).subjects(stream + ".a").storageType(StorageType.Memory).maxAge(Duration.ofHours(2)).build()))
                .await().atMost(TIMEOUT);

        assertThat(warnings).anyMatch(warning -> warning.contains(stream) && warning.contains("max-age"));
        assertThat(serverStream(stream).getMaxAge()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void existingConsumerThatDiffersFromItsConfigurationLogsAWarning() throws Exception {
        final var stream = uniqueName("drift-consumer-stream");
        final var consumer = uniqueName("drift-consumer");
        addStream(stream, stream + ".a");
        jetStreamManagement().addOrUpdateConsumer(stream, io.nats.client.api.ConsumerConfiguration.builder()
                .name(consumer).durable(consumer).ackWait(Duration.ofSeconds(30)).build());

        client.consumerManagement(stream).addIfAbsent(ConsumerConfiguration.of(io.nats.client.api.ConsumerConfiguration
                .builder().name(consumer).durable(consumer).ackWait(Duration.ofSeconds(60)).build())).await().atMost(TIMEOUT);

        assertThat(warnings).anyMatch(warning -> warning.contains(consumer) && warning.contains("acknowledge-wait"));
    }

    @Test
    void existingKeyValueStoreThatDiffersFromItsConfigurationLogsAWarning() throws Exception {
        final var bucket = uniqueName("drift-kv");
        client.nativeConnection().keyValueManagement().create(io.nats.client.api.KeyValueConfiguration.builder()
                .name(bucket).maxHistoryPerKey(1).storageType(StorageType.Memory).build());

        client.keyValueManagement().addIfAbsent(KeyValueConfiguration.of(io.nats.client.api.KeyValueConfiguration
                .builder().name(bucket).maxHistoryPerKey(5).storageType(StorageType.Memory).build()))
                .await().atMost(TIMEOUT);

        assertThat(warnings).anyMatch(warning -> warning.contains(bucket) && warning.contains("max-history-per-key"));
    }

    @Test
    void existingObjectStoreThatDiffersFromItsConfigurationLogsAWarning() throws Exception {
        final var bucket = uniqueName("drift-os");
        client.nativeConnection().objectStoreManagement().create(io.nats.client.api.ObjectStoreConfiguration.builder()
                .name(bucket).storageType(StorageType.Memory).build());

        client.objectStoreManagement().addIfAbsent(ObjectStoreConfiguration.of(io.nats.client.api.ObjectStoreConfiguration
                .builder().name(bucket).storageType(StorageType.Memory).description("changed").build()))
                .await().atMost(TIMEOUT);

        assertThat(warnings).anyMatch(warning -> warning.contains(bucket) && warning.contains("description"));
    }

    private interface Action {
        void run() throws Exception;
    }

    /**
     * Runs the action while the only event loop is busy, so anything the action waits for that is scheduled on the
     * event loop does not happen.
     */
    private void whileTheEventLoopIsBlocked(Action action) throws Exception {
        final var blocked = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        vertx.runOnContext(ignored -> {
            blocked.countDown();
            try {
                release.await(TIMEOUT.toSeconds() * 3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertThat(blocked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        try {
            action.run();
        } finally {
            release.countDown();
        }
    }

    private void addStream(String stream, String... subjects) throws Exception {
        jetStreamManagement().addStream(io.nats.client.api.StreamConfiguration.builder().name(stream).subjects(subjects)
                .storageType(StorageType.Memory).build());
    }

    private io.nats.client.api.StreamConfiguration serverStream(String stream) throws Exception {
        return jetStreamManagement().getStreamInfo(stream).getConfiguration();
    }

    private io.nats.client.JetStreamManagement jetStreamManagement() throws Exception {
        return client.nativeConnection().jetStreamManagement();
    }

    private static String uniqueName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
