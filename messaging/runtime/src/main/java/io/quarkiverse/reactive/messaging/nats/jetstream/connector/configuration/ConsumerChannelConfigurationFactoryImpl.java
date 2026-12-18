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
        return ConsumerChannelConfigurationImpl.builder()
                .name(channelConfig.getChannel())
                .stream(channelConfig.getStream()
                        .orElseThrow(() -> new IllegalArgumentException(
                                String.format("Missing stream for channel: %s", channelConfig.getChannel()))))
                .retryBackoff(channelConfig.getRetryBackoff().map(Duration::ofMillis))
                .datasource(channelConfig.getDatasource())
                .consumer(channelConfig.getConsumer())
                .batchSize(channelConfig.getBatchSize())
                .timeout(Duration.ofMillis(channelConfig.getTimeout()))
                .payloadType(channelConfig.getPayloadType().map(this::loadClass))
                .retryMaxBackoff(Optional.of(Duration.ofMillis(channelConfig.getRetryMaxBackoff())))
                .ackMode(ackMode(channelConfig.getChannel(), channelConfig.getAckMode()))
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
