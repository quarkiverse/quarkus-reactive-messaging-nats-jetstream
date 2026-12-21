package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class RetryBackoffTest {

    @Test
    void doublesUpToMaximum() {
        final var backoff = new RetryBackoff(Duration.ofMillis(100), Duration.ofMillis(500));

        assertThat(IntStream.range(0, 6).mapToObj(i -> backoff.next().toMillis()))
                .containsExactly(100L, 200L, 400L, 500L, 500L, 500L);
    }

    @Test
    void neverOverflows() {
        final var backoff = new RetryBackoff(Duration.ofMillis(100), Duration.ofMillis(Long.MAX_VALUE));

        IntStream.range(0, 100).forEach(i -> assertThat(backoff.next()).isPositive());
    }

    @Test
    void startsAgainFromInitialAfterReset() {
        final var backoff = new RetryBackoff(Duration.ofMillis(100), Duration.ofSeconds(60));
        IntStream.range(0, 10).forEach(i -> backoff.next());

        backoff.reset();

        assertThat(backoff.next()).isEqualTo(Duration.ofMillis(100));
    }

    @Test
    void maximumIsNeverBelowInitial() {
        final var backoff = new RetryBackoff(Duration.ofSeconds(10), Duration.ofSeconds(1));

        assertThat(backoff.next()).isEqualTo(Duration.ofSeconds(10));
        assertThat(backoff.next()).isEqualTo(Duration.ofSeconds(10));
    }
}
