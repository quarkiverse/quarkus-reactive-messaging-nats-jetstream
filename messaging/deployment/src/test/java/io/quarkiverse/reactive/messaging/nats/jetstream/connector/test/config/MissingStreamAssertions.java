package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The startup failure an {@code Outgoing channel} without a {@code stream} must produce, whether the channel is used by an
 * emitter or by {@code Request/reply}.
 */
final class MissingStreamAssertions {

    private MissingStreamAssertions() {
    }

    static Consumer<Throwable> failsWithMissingStream(final String channel) {
        return failure -> {
            final List<String> messages = new ArrayList<>();
            for (Throwable t = failure; t != null; t = t.getCause()) {
                messages.add(t.getClass().getName() + ": " + t.getMessage());
            }
            assertThat(messages).anySatisfy(message -> assertThat(message)
                    .isEqualTo(IllegalArgumentException.class.getName() + ": Missing stream for channel: " + channel));
        };
    }
}
