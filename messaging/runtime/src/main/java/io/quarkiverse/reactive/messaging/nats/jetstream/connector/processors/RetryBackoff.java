package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Exponential retry backoff: doubles from the initial backoff on every attempt up to the maximum backoff, and starts
 * again from the initial backoff once reset after a successful attempt.
 */
final class RetryBackoff {
    private final Duration initial;
    private final Duration max;
    private final AtomicInteger attempts = new AtomicInteger();

    RetryBackoff(Duration initial, Duration max) {
        this.initial = initial;
        this.max = max.compareTo(initial) < 0 ? initial : max;
    }

    /**
     * The delay before the next attempt.
     */
    Duration next() {
        final var attempt = attempts.getAndUpdate(current -> current < Integer.MAX_VALUE ? current + 1 : current);
        final var maxMillis = max.toMillis();
        var delay = Math.max(initial.toMillis(), 1);
        for (int i = 0; i < attempt && delay < maxMillis; i++) {
            delay = delay > maxMillis / 2 ? maxMillis : delay * 2;
        }
        return Duration.ofMillis(Math.min(delay, maxMillis));
    }

    void reset() {
        attempts.set(0);
    }
}
