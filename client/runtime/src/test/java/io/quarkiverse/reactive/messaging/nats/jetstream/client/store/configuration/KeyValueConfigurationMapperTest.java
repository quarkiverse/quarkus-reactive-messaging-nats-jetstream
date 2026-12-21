package io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class KeyValueConfigurationMapperTest {

    @Test
    void limitMarkerTtlEnablesPerMessageTtl() {
        final var configuration = KeyValueConfiguration.of(configuration(Optional.of(Duration.ofSeconds(5))));

        assertThat(configuration.getLimitMarkerTtl()).isEqualTo(Duration.ofSeconds(5));
        assertThat(configuration.getBackingConfig().getSubjectDeleteMarkerTtl()).isEqualTo(Duration.ofSeconds(5));
        assertThat(configuration.getBackingConfig().getAllowMessageTtl()).isTrue();
    }

    @Test
    void noLimitMarkerTtlLeavesPerMessageTtlDisabled() {
        final var configuration = KeyValueConfiguration.of(configuration(Optional.empty()));

        assertThat(configuration.getLimitMarkerTtl()).isNull();
        assertThat(configuration.getBackingConfig().getAllowMessageTtl()).isFalse();
    }

    @Test
    void limitMarkerTtlIsMappedBack() {
        final var configuration = KeyValueConfiguration
                .of(KeyValueConfiguration.of(configuration(Optional.of(Duration.ofSeconds(5)))));

        assertThat(configuration.limitMarkerTtl()).contains(Duration.ofSeconds(5));
    }

    @Test
    void maximumValueSizeIsMapped() {
        final var configuration = KeyValueConfiguration.of(builder(Optional.empty())
                .maximumValueSize(Optional.of(1024))
                .build());

        assertThat(configuration.getMaximumValueSize()).isEqualTo(1024);
    }

    @Test
    void unsetMaximumValueSizeIsUnlimited() {
        final var configuration = KeyValueConfiguration.of(configuration(Optional.empty()));

        assertThat(configuration.getMaximumValueSize()).isEqualTo(-1);
    }

    @Test
    void sourcesAreMapped() {
        final var configuration = KeyValueConfiguration.of(builder(Optional.empty())
                .sources(List.of(source("KV_first", "$KV.first.>"), source("KV_second", null)))
                .build());

        assertThat(configuration.getSources()).extracting(io.nats.client.api.Source::getName)
                .containsExactly("KV_first", "KV_second");
        assertThat(configuration.getSources().get(0).getFilterSubject()).isEqualTo("$KV.first.>");
    }

    private static SourceImpl source(String name, String filterSubject) {
        return SourceImpl.builder()
                .sourceName(name)
                .name(name)
                .startSequence(0)
                .startTime(Optional.empty())
                .filterSubject(Optional.ofNullable(filterSubject))
                .external(Optional.empty())
                .subjectTransforms(List.of())
                .consumerSource(Optional.empty())
                .build();
    }

    private static KeyValueConfiguration configuration(Optional<Duration> limitMarkerTtl) {
        return builder(limitMarkerTtl).build();
    }

    private static KeyValueConfigurationImpl.KeyValueConfigurationImplBuilder builder(Optional<Duration> limitMarkerTtl) {
        return KeyValueConfigurationImpl.builder()
                .bucketName("test")
                .description(Optional.empty())
                .storageType(StorageType.Memory)
                .maxBucketSize(Optional.empty())
                .maxHistoryPerKey(1)
                .ttl(Optional.empty())
                .replicas(1)
                .compression(false)
                .placement(Optional.empty())
                .metadata(Map.of())
                .maximumValueSize(Optional.empty())
                .mirror(Optional.empty())
                .limitMarkerTtl(limitMarkerTtl)
                .sources(List.of())
                .republish(Optional.empty());
    }
}
