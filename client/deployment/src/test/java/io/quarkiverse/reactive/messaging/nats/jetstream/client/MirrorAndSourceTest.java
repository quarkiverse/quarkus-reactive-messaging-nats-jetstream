package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;

import jakarta.inject.Inject;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.External;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.Mirror;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.Source;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.StreamConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.SubjectTransform;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * Streams and key-value stores configured with mirrors and sources are created on the server exactly as configured.
 * Every assertion reads the configuration back from the server. Mirror streams are created both from
 * {@code application.properties}, where a mirror stream has no subjects, and through the {@link Client}.
 */
public class MirrorAndSourceTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .withConfigurationResource("application-mirror-source.properties");

    @Inject
    Client client;

    @Test
    void streamIsCreatedWithMirrorStartingAtSequence() {
        addStream(io.nats.client.api.StreamConfiguration.builder()
                .name("mirror-by-sequence")
                .storageType(io.nats.client.api.StorageType.Memory)
                .mirror(io.nats.client.api.Mirror.builder()
                        .sourceName("origin")
                        .startSeq(2)
                        .filterSubject("origin.orders")
                        .external(io.nats.client.api.External.builder().api("$JS.remote.API").deliver("remote.deliver")
                                .build())
                        .build())
                .build());

        final var mirror = streamConfiguration("mirror-by-sequence").mirror().orElseThrow();

        assertThat(mirror.name()).isEqualTo("origin");
        assertThat(mirror.startSequence()).isEqualTo(2);
        assertThat(mirror.startTime()).isEmpty();
        assertThat(mirror.filterSubject()).contains("origin.orders");
        assertThat(mirror.external().flatMap(External::api)).contains("$JS.remote.API");
        assertThat(mirror.external().flatMap(External::deliver)).contains("remote.deliver");
    }

    @Test
    void streamIsCreatedWithMirrorStartingAtTime() {
        addStream(io.nats.client.api.StreamConfiguration.builder()
                .name("mirror-by-time")
                .storageType(io.nats.client.api.StorageType.Memory)
                .mirror(io.nats.client.api.Mirror.builder()
                        .sourceName("origin")
                        .startTime(ZonedDateTime.parse("2026-01-02T03:04:05Z"))
                        .subjectTransforms(io.nats.client.api.SubjectTransform.builder().source("origin.>")
                                .destination("mirrored.>").build())
                        .build())
                .build());

        final var mirror = streamConfiguration("mirror-by-time").mirror().orElseThrow();

        assertThat(mirror.name()).isEqualTo("origin");
        assertThat(mirror.startTime()).hasValueSatisfying(
                startTime -> assertThat(startTime.toInstant()).isEqualTo(Instant.parse("2026-01-02T03:04:05Z")));
        assertThat(mirror.subjectTransforms()).extracting(SubjectTransform::source, SubjectTransform::destination)
                .containsExactly(tuple("origin.>", "mirrored.>"));
    }

    @Test
    void mirrorStreamIsCreatedFromConfigurationWithoutSubjects() {
        final var configuration = streamConfiguration("configured-mirror");

        assertThat(configuration.subjects()).isEmpty();
        assertThat(configuration.mirror()).hasValueSatisfying(mirror -> {
            assertThat(mirror.name()).isEqualTo("origin");
            assertThat(mirror.startSequence()).isZero();
        });
    }

    @Test
    void sourceNeedsOnlyItsName() {
        assertThat(streamConfiguration("minimal-sourced").sources()).extracting(Source::name, Source::startSequence)
                .containsExactly(tuple("origin", 0L));
    }

    @Test
    void keyValueStoreIsCreatedWithSources() {
        final var status = client.keyValue("kv-sourced").status().await().atMost(TIMEOUT);

        assertThat(status.configuration().sources()).extracting(Source::name).containsExactly("KV_kv-origin");
    }

    @Test
    void streamIsCreatedWithSources() {
        assertSourcesAsConfigured(streamConfiguration("sourced"));
    }

    @Test
    void keyValueStoreIsCreatedWithMirror() {
        final var status = client.keyValue("kv-mirror").status().await().atMost(TIMEOUT);

        assertThat(status.configuration().mirror()).map(Mirror::name).contains("KV_kv-origin");
    }

    @Test
    void addingAndRemovingSubjectOnSourcedStreamKeepsSources() {
        final var added = client.streamManagement().addSubject("sourced", "sourced.extra").await().atMost(TIMEOUT);

        assertThat(added.configuration().subjects()).containsExactlyInAnyOrder("sourced.local", "sourced.extra");
        assertSourcesAsConfigured(streamConfiguration("sourced"));

        final var removed = client.streamManagement().removeSubject("sourced", "sourced.extra").await().atMost(TIMEOUT);

        assertThat(removed.configuration().subjects()).containsExactly("sourced.local");
        assertSourcesAsConfigured(streamConfiguration("sourced"));
    }

    private void assertSourcesAsConfigured(StreamConfiguration configuration) {
        assertThat(configuration.sources()).extracting(Source::name, Source::startSequence)
                .containsExactlyInAnyOrder(tuple("origin", 3L), tuple("other-origin", 0L));
        final var origin = source(configuration, "origin");
        assertThat(origin.filterSubject()).contains("origin.orders");
        final var other = source(configuration, "other-origin");
        assertThat(other.subjectTransforms()).extracting(SubjectTransform::source, SubjectTransform::destination)
                .containsExactly(tuple("other.>", "copied.>"));
    }

    private static Source source(StreamConfiguration configuration, String name) {
        return configuration.sources().stream().filter(source -> source.name().equals(name)).findFirst().orElseThrow();
    }

    /** Creates the stream through the {@link Client} from a configuration built with the NATS API. */
    private void addStream(io.nats.client.api.StreamConfiguration configuration) {
        client.streamManagement().addIfAbsent(StreamConfiguration.of(configuration)).await().atMost(TIMEOUT);
    }

    private StreamConfiguration streamConfiguration(String stream) {
        return client.streamManagement().stream(stream).await().atMost(TIMEOUT).configuration();
    }
}
