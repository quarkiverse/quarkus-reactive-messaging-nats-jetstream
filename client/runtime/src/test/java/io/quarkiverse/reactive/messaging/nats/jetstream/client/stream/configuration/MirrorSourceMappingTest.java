package io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

import io.nats.client.api.External;
import io.nats.client.api.Mirror;
import io.nats.client.api.Source;
import io.nats.client.api.SubjectTransform;

class MirrorSourceMappingTest {

    private static final ZonedDateTime START_TIME = ZonedDateTime.of(2024, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void mirrorIsMappedToNats() {
        final var nats = io.nats.client.api.StreamConfiguration.builder()
                .name("mirror")
                .mirror(Mirror.builder()
                        .name("origin")
                        .startSeq(42)
                        .startTime(START_TIME)
                        .filterSubject("orders.>")
                        .external(new External("$JS.hub.API", "deliver.hub"))
                        .subjectTransforms(new SubjectTransform("orders.>", "mirrored.>"))
                        .build())
                .build();

        final var mirror = StreamConfiguration.of(StreamConfiguration.of(nats)).getMirror();

        assertThat(mirror).isNotNull();
        assertThat(mirror.getName()).isEqualTo("origin");
        assertThat(mirror.getStartSeq()).isEqualTo(42);
        assertThat(mirror.getStartTime()).isEqualTo(START_TIME);
        assertThat(mirror.getFilterSubject()).isEqualTo("orders.>");
        assertThat(mirror.getExternal().getApi()).isEqualTo("$JS.hub.API");
        assertThat(mirror.getExternal().getDeliver()).isEqualTo("deliver.hub");
        assertThat(mirror.getSubjectTransforms())
                .extracting(SubjectTransform::getSource, SubjectTransform::getDestination)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("orders.>", "mirrored.>"));
    }

    @Test
    void sourcesAreMappedToNats() {
        final var nats = io.nats.client.api.StreamConfiguration.builder()
                .name("aggregate")
                .subjects("aggregate")
                .sources(Source.builder().name("first").filterSubject("first.>").build(),
                        Source.builder().name("second").startSeq(7).build())
                .build();

        final var sources = StreamConfiguration.of(StreamConfiguration.of(nats)).getSources();

        assertThat(sources).extracting(Source::getName).containsExactly("first", "second");
        assertThat(sources.get(0).getFilterSubject()).isEqualTo("first.>");
        assertThat(sources.get(1).getStartSeq()).isEqualTo(7);
    }
}
