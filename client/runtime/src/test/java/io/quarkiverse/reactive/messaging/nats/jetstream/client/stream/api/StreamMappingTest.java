package io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import io.nats.client.api.StreamInfo;
import io.nats.client.support.JsonParser;

class StreamMappingTest {

    private static final String STATE = "\"state\":{\"messages\":0,\"bytes\":0,\"first_seq\":0,\"last_seq\":0,\"consumer_count\":0},"
            + "\"created\":\"2024-01-01T00:00:00Z\"";

    @Test
    void streamWithMirror() throws Exception {
        final var streamInfo = new StreamInfo(JsonParser.parse("{\"config\":{\"name\":\"M\",\"retention\":\"limits\","
                + "\"storage\":\"file\",\"discard\":\"old\",\"num_replicas\":1,\"mirror\":{\"name\":\"A\",\"filter_subject\":\"a.>\"}},"
                + "\"mirror\":{\"name\":\"A\",\"filter_subject\":\"a.>\",\"lag\":3,\"active\":1000}," + STATE + "}"));

        final var stream = Stream.of(streamInfo);

        assertThat(stream.mirror()).hasValueSatisfying(mirror -> {
            assertThat(mirror.name()).isEqualTo("A");
            assertThat(mirror.lag()).isEqualTo(3);
            assertThat(mirror.subjectTransforms()).isEmpty();
        });
        assertThat(stream.configuration().mirror()).hasValueSatisfying(mirror -> {
            assertThat(mirror.name()).isEqualTo("A");
            assertThat(mirror.filterSubject()).contains("a.>");
            assertThat(mirror.subjectTransforms()).isEmpty();
        });
    }

    @Test
    void streamWithSources() throws Exception {
        final var streamInfo = new StreamInfo(JsonParser.parse("{\"config\":{\"name\":\"S\",\"subjects\":[\"s\"],"
                + "\"retention\":\"limits\",\"storage\":\"file\",\"discard\":\"old\",\"num_replicas\":1,"
                + "\"sources\":[{\"name\":\"A\"},{\"name\":\"B\"}]},"
                + "\"sources\":[{\"name\":\"A\",\"lag\":0,\"active\":1000},{\"name\":\"B\",\"lag\":0,\"active\":1000}],"
                + STATE + "}"));

        final var stream = Stream.of(streamInfo);

        assertThat(stream.sources()).extracting(Source::name).containsExactly("A", "B");
        assertThat(stream.sources()).allSatisfy(source -> assertThat(source.subjectTransforms()).isEmpty());
        assertThat(stream.configuration().sources())
                .extracting(io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.Source::name)
                .containsExactly("A", "B");
    }
}
