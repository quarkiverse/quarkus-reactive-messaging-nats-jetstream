package io.quarkiverse.reactive.messaging.nats.jetstream.client.message;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class PayloadTypeTest {

    record Foo(String name) {
    }

    private final JacksonSerializer serializer = new JacksonSerializer(new ObjectMapper());

    @Test
    void arrayPayloadTypeIsResolved() {
        final var headers = PublishHeaders.of();
        headers.setPayloadType(String[].class);

        assertThat(headers.<String[]> payloadType()).contains(String[].class);
    }

    @Test
    void stringArrayPayloadRoundTrips() {
        final var bytes = serializer.toBytes(new String[] { "a", "b" });

        assertThat(serializer.readValue(bytes, String[].class)).containsExactly("a", "b");
    }

    @Test
    void byteArrayPayloadIsPassedThroughRaw() {
        final var raw = new byte[] { 0, 1, 2, (byte) 0xff };

        assertThat(serializer.readValue(serializer.toBytes(raw), byte[].class)).isSameAs(raw);
    }

    @Test
    void emptyDataIsReadAsNull() {
        assertThat(serializer.readValue(new byte[0], Foo.class)).isNull();
        assertThat(serializer.readValue(serializer.toBytes(null), Foo.class)).isNull();
    }
}
