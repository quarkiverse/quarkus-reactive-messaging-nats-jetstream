package io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.smallrye.config.WithDefault;

class StreamConfigurationNoAckTest {

    @Test
    void noAckDefaultsToFalse() throws Exception {
        assertThat(StreamConfiguration.class.getMethod("noAck").getAnnotation(WithDefault.class).value())
                .isEqualTo("false");
    }

    @Test
    void noAckIsMapped() {
        final var configuration = configuration(true);

        assertThat(configuration.noAck()).isTrue();
        assertThat(StreamConfiguration.of(configuration).getNoAck()).isTrue();
        assertThat(StreamConfiguration.of(configuration, List.of("orders")).noAck()).isTrue();
    }

    @Test
    void ackIsMapped() {
        final var configuration = configuration(false);

        assertThat(StreamConfiguration.of(configuration).getNoAck()).isFalse();
        assertThat(StreamConfiguration.of(configuration, List.of("orders")).noAck()).isFalse();
    }

    private static StreamConfiguration configuration(boolean noAck) {
        return StreamConfiguration.of(io.nats.client.api.StreamConfiguration.builder()
                .name("orders")
                .subjects("orders")
                .noAck(noAck)
                .build());
    }
}
