package io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.config.Config;
import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.AcknowledgeMode;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.JetStreamConnectorIncomingConfiguration;

@ApplicationScoped
public class ConsumerChannelConfigurationFactoryImpl implements ConsumerChannelConfigurationFactory {

    @Override
    public @NonNull ConsumerChannelConfiguration create(@NonNull Config config) {
        final var channelConfig = new JetStreamConnectorIncomingConfiguration(config);
        final var channel = channelConfig.getChannel();
        final var stream = channelConfig.getStream()
                .orElseThrow(() -> new IllegalArgumentException(
                        String.format("Missing stream for channel: %s", channel)));
        final var consumer = channelConfig.getConsumer()
                .orElseThrow(() -> new IllegalArgumentException(String.format(
                        "Missing consumer for channel: %s. Set mp.messaging.incoming.%s.consumer to the name of a pull consumer on stream %s",
                        channel, baseChannelName(channel), stream)));
        return ConsumerChannelConfigurationImpl.builder()
                .name(channel)
                .stream(stream)
                .retryBackoff(channelConfig.getRetryBackoff().map(Duration::ofMillis))
                .datasource(channelConfig.getDatasource())
                .consumer(Optional.of(consumer))
                .batchSize(channelConfig.getBatchSize())
                .timeout(Duration.ofMillis(channelConfig.getTimeout()))
                .payloadType(channelConfig.getPayloadType().map(this::loadClass))
                .retryMaxBackoff(Optional.of(Duration.ofMillis(channelConfig.getRetryMaxBackoff())))
                .ackMode(ackMode(channel, channelConfig.getAckMode()))
                .failureStrategy(FailureStrategy.of(channelConfig.getFailureStrategy(), channel))
                .build();
    }

    private static AcknowledgeMode ackMode(String channel, String ackMode) {
        try {
            return AcknowledgeMode.valueOf(ackMode.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(String.format(
                    "Invalid ack-mode '%s' for channel: %s, expected 'sync' or 'async'", ackMode, channel), e);
        }
    }

    /**
     * The configured name of a channel: a channel using the {@code concurrency} attribute is asked for as
     * {@code channel$index}.
     */
    private static String baseChannelName(String channel) {
        final int separator = channel.lastIndexOf('$');
        return separator > 0 ? channel.substring(0, separator) : channel;
    }

    @SuppressWarnings("unchecked")
    private <T> Class<T> loadClass(String type) {
        try {
            final ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            return (Class<T>) classLoader.loadClass(type);
        } catch (ClassNotFoundException e) {
            throw new RuntimeException(e);
        }
    }
}
