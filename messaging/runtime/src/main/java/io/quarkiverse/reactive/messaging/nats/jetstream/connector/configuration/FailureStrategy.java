package io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

import org.jspecify.annotations.NonNull;

/**
 * What an incoming channel does with a message the application nacks, configured with the channel's
 * {@code failure-strategy} attribute. A nack whose metadata carries a
 * {@link io.quarkiverse.reactive.messaging.nats.jetstream.client.message.NotAcknowledgeMetadata} is done as that
 * metadata says, whatever the strategy.
 */
public enum FailureStrategy {
    /**
     * Naks the message, so that the server redelivers it. The default.
     */
    NAK,
    /**
     * Terminates the message, so that the server does not redeliver it.
     */
    TERM,
    /**
     * Naks the message and fails the channel: it stops receiving messages and reports itself as not ready.
     */
    FAIL;

    /**
     * @param value the configured value, {@code nak}, {@code term} or {@code fail}, ignoring case
     * @param channel the channel, for the error message
     * @return the failure strategy
     * @throws IllegalArgumentException if the value is none of them
     */
    static @NonNull FailureStrategy of(@NonNull String value, @NonNull String channel) {
        return Arrays.stream(values())
                .filter(strategy -> strategy.name().equalsIgnoreCase(value.trim()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(String.format(
                        "Invalid failure-strategy '%s' for channel: %s. Use one of: %s", value, channel,
                        Arrays.stream(values()).map(strategy -> strategy.name().toLowerCase(Locale.ROOT))
                                .collect(Collectors.joining(", ")))));
    }
}
