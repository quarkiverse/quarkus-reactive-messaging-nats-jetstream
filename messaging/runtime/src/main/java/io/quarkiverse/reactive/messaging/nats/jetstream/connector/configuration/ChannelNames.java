package io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration;

import org.jspecify.annotations.NonNull;

/**
 * Channel names as SmallRye Reactive Messaging asks for them.
 */
public final class ChannelNames {

    private ChannelNames() {
    }

    /**
     * The configured name of a channel: a channel using the {@code concurrency} attribute is asked for as
     * {@code channel$index}.
     *
     * @param channel the channel name as asked for
     * @return the name the channel is configured with
     */
    public static @NonNull String configured(@NonNull String channel) {
        final int separator = channel.lastIndexOf('$');
        return separator > 0 ? channel.substring(0, separator) : channel;
    }
}
