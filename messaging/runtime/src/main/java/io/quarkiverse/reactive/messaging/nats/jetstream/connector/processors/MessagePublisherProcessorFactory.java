package io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors;

import static io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration.DEFAULT_DATASOURCE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.Config;
import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.Datasources;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration.ClientConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ConsumerChannelConfiguration;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ConsumerChannelConfigurationFactory;

@ApplicationScoped
public class MessagePublisherProcessorFactory {
    private final Instance<Client> clients;
    private final ConsumerChannelConfigurationFactory channelConfigurationFactory;
    private final ClientConfiguration clientConfiguration;

    @Inject
    public MessagePublisherProcessorFactory(@Any Instance<Client> clients,
            ConsumerChannelConfigurationFactory channelConfigurationFactory,
            ClientConfiguration clientConfiguration) {
        this.clients = clients;
        this.channelConfigurationFactory = channelConfigurationFactory;
        this.clientConfiguration = clientConfiguration;
    }

    /**
     * The constructor of 4.0.2: consumers configured as push are not detected before binding.
     */
    public MessagePublisherProcessorFactory(@Any Instance<Client> clients,
            ConsumerChannelConfigurationFactory channelConfigurationFactory) {
        this(clients, channelConfigurationFactory, null);
    }

    public MessagePublisherProcessor<?> create(@NonNull final Config configuration) {
        final var channelConfiguration = channelConfigurationFactory.create(configuration);
        final var datasource = channelConfiguration.datasource().orElse(DEFAULT_DATASOURCE);
        verifyPullConsumer(channelConfiguration, datasource);
        return new MessagePublisherProcessor<>(channelConfiguration, Datasources.client(clients, datasource));
    }

    /**
     * An incoming channel always binds its consumer as pull, so a consumer configured for the channel's datasource
     * as push is a configuration mistake. A consumer that is not configured is not checked: it may be created by
     * another system, and the channel retries until it exists.
     */
    private void verifyPullConsumer(ConsumerChannelConfiguration channelConfiguration, String datasource) {
        if (clientConfiguration == null) {
            return;
        }
        final var consumer = channelConfiguration.getConsumer();
        Datasources.configuration(clientConfiguration, datasource).stream()
                .flatMap(configuration -> configuration.consumers().values().stream())
                .filter(candidate -> consumer.equals(candidate.name())
                        && channelConfiguration.stream().equals(candidate.stream()))
                .filter(candidate -> candidate.pushOptions().isPresent())
                .findAny()
                .ifPresent(candidate -> {
                    throw new IllegalArgumentException(String.format(
                            "Consumer %s on stream %s is configured as a push consumer, but it is bound to channel: %s. "
                                    + "Incoming channels always bind their consumer as pull: remove the push-options of the consumer",
                            consumer, channelConfiguration.stream(), channelConfiguration.name()));
                });
    }
}
