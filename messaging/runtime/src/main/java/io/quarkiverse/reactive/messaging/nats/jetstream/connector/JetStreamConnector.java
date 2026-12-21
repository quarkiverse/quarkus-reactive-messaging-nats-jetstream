package io.quarkiverse.reactive.messaging.nats.jetstream.connector;

import static io.smallrye.reactive.messaging.annotations.ConnectorAttribute.Direction.*;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Reception;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;

import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.spi.Connector;
import org.eclipse.microprofile.reactive.messaging.spi.ConnectorFactory;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessageProcessor;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessagePublisherProcessor;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessagePublisherProcessorFactory;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessageSubscriberProcessor;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessageSubscriberProcessorFactory;
import io.quarkus.runtime.ShutdownEvent;
import io.smallrye.reactive.messaging.annotations.ConnectorAttribute;
import io.smallrye.reactive.messaging.connector.InboundConnector;
import io.smallrye.reactive.messaging.connector.OutboundConnector;
import io.smallrye.reactive.messaging.health.HealthReport;
import io.smallrye.reactive.messaging.health.HealthReporter;
import io.smallrye.reactive.messaging.providers.helpers.CDIUtils;

@SuppressWarnings({ "rawtypes" })
@ApplicationScoped
@Connector(JetStreamConnector.CONNECTOR_NAME)
@ConnectorAttribute(name = "stream", description = "The name of the stream", direction = INCOMING_AND_OUTGOING, type = "String")
@ConnectorAttribute(name = "subject", description = "The name of the subject", direction = OUTGOING, type = "String")
@ConnectorAttribute(name = "consumer", description = "The name of the consumer", direction = INCOMING, type = "String")
@ConnectorAttribute(name = "payload-type", description = "The payload type", direction = INCOMING, type = "String")
@ConnectorAttribute(name = "batch-size", description = "The batch size", direction = INCOMING, type = "int", defaultValue = "100")
@ConnectorAttribute(name = "timeout", description = "The timeout in milliseconds for pulling messages", direction = INCOMING, type = "Long", defaultValue = "1000")
@ConnectorAttribute(name = "retry-backoff", description = "The retry backoff in milliseconds for retry processing messages", direction = INCOMING_AND_OUTGOING, type = "Long")
@ConnectorAttribute(name = "retry-max-backoff", description = "The maximum retry backoff in milliseconds; the exponentially growing retry backoff never exceeds it (default 60000)", direction = INCOMING_AND_OUTGOING, type = "Long")
@ConnectorAttribute(name = "max-inflight", description = "The maximum number of messages published concurrently. The default of 1 publishes messages one after the other, so they are stored in the order they are sent", direction = OUTGOING, type = "int", defaultValue = "1")
@ConnectorAttribute(name = "datasource", description = "The name of the datasource", direction = INCOMING_AND_OUTGOING, type = "String")
@ConnectorAttribute(name = "reply.subject", description = "The subject on which replies are expected when using JetStreamRequestReply. Defaults to the channel subject with '.replies' appended.", direction = OUTGOING, type = "String")
@ConnectorAttribute(name = "reply.timeout", description = "How long to wait for a reply in milliseconds when using JetStreamRequestReply", direction = OUTGOING, type = "Long", defaultValue = "5000")
@ConnectorAttribute(name = "reply.inactive-threshold", description = "How long NATS keeps an idle request/reply consumer before reclaiming it, in milliseconds", direction = OUTGOING, type = "Long", defaultValue = "60000")
@ConnectorAttribute(name = "reply.correlation-id.handler", description = "The @Identifier of the CorrelationIdHandler bean used to generate and parse correlation ids (default 'uuid')", direction = OUTGOING, type = "String")
@ConnectorAttribute(name = "reply.failure.handler", description = "The @Identifier of the ReplyFailureHandler bean used to turn reply payloads into failures", direction = OUTGOING, type = "String")
public class JetStreamConnector implements InboundConnector, OutboundConnector, HealthReporter {
    public static final String CONNECTOR_NAME = "quarkus-jetstream";

    private final Instance<MessagePublisherProcessor> publisherProcessors;
    private final Instance<MessageSubscriberProcessor> subscriberProcessors;
    private final MessagePublisherProcessorFactory publisherProcessorFactory;
    private final MessageSubscriberProcessorFactory subscriberProcessorFactory;

    /**
     * The processors handed out to SmallRye Reactive Messaging, which are the ones reporting health.
     */
    private final List<MessageProcessor> processors = new CopyOnWriteArrayList<>();

    /**
     * The processors created by the connector itself, because no CDI bean was registered for their channel at build
     * time. Unlike the CDI managed ones they are stopped by the connector on shutdown.
     */
    private final List<MessageProcessor> unmanagedProcessors = new CopyOnWriteArrayList<>();

    public JetStreamConnector(@Any Instance<MessagePublisherProcessor> publisherProcessors,
            @Any Instance<MessageSubscriberProcessor> subscriberProcessors,
            MessagePublisherProcessorFactory publisherProcessorFactory,
            MessageSubscriberProcessorFactory subscriberProcessorFactory) {
        this.publisherProcessors = publisherProcessors;
        this.subscriberProcessors = subscriberProcessors;
        this.publisherProcessorFactory = publisherProcessorFactory;
        this.subscriberProcessorFactory = subscriberProcessorFactory;
    }

    /**
     * Uses the processor CDI bean registered at build time for the channel. A channel that is not known at build time,
     * for example because it is only configured at runtime, gets an unmanaged processor instead.
     */
    @SuppressWarnings("ReactiveStreamsUnusedPublisher")
    @Override
    public Flow.Publisher<? extends Message<?>> getPublisher(Config config) {
        final var channel = config.getValue(ConnectorFactory.CHANNEL_NAME_ATTRIBUTE, String.class);
        final MessagePublisherProcessor<?> processor = CDIUtils.getInstanceById(publisherProcessors, channel,
                () -> unmanaged(publisherProcessorFactory.create(config)));
        processors.add(processor);
        return processor.publisher();
    }

    @Override
    public Flow.Subscriber<? extends Message<?>> getSubscriber(Config config) {
        final var channel = config.getValue(ConnectorFactory.CHANNEL_NAME_ATTRIBUTE, String.class);
        final MessageSubscriberProcessor<?> processor = CDIUtils.getInstanceById(subscriberProcessors, channel,
                () -> unmanaged(subscriberProcessorFactory.create(config)));
        processors.add(processor);
        return processor.subscriber();
    }

    @Override
    public HealthReport getReadiness() {
        final HealthReport.HealthReportBuilder builder = HealthReport.builder();
        processors.forEach(processor -> {
            final var readiness = processor.readiness();
            builder.add(new HealthReport.ChannelInfo(processor.channelConfiguration().name(), readiness.healthy(),
                    readiness.message()));
        });
        return builder.build();
    }

    @Override
    public HealthReport getLiveness() {
        final HealthReport.HealthReportBuilder builder = HealthReport.builder();
        processors.forEach(processor -> {
            final var liveness = processor.liveness();
            builder.add(new HealthReport.ChannelInfo(processor.channelConfiguration().name(), liveness.healthy(),
                    liveness.message()));
        });
        return builder.build();
    }

    /**
     * Stops the incoming channels as soon as the application starts shutting down, before any bean is destroyed: the
     * connection of the client may be closed before the processor beans are destroyed, and a processor that is not
     * stopped yet reports the subscription that the closed connection ends as an error. Outgoing channels are left
     * running, so a message the application still sends while shutting down is published.
     */
    void stopIncomingChannelsOnShutdown(@Observes(notifyObserver = Reception.IF_EXISTS) ShutdownEvent event) {
        processors.stream()
                .filter(MessagePublisherProcessor.class::isInstance)
                .forEach(JetStreamConnector::stop);
    }

    @PreDestroy
    void stopUnmanagedProcessors() {
        unmanagedProcessors.forEach(JetStreamConnector::stop);
    }

    private static void stop(MessageProcessor processor) {
        if (processor instanceof MessagePublisherProcessor<?> publisherProcessor) {
            publisherProcessor.stop();
        } else if (processor instanceof MessageSubscriberProcessor<?> subscriberProcessor) {
            subscriberProcessor.stop();
        }
    }

    private <T extends MessageProcessor> T unmanaged(T processor) {
        unmanagedProcessors.add(processor);
        return processor;
    }
}
