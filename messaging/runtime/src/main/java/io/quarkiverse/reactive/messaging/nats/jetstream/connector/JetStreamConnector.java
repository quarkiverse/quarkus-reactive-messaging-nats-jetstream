package io.quarkiverse.reactive.messaging.nats.jetstream.connector;

import static io.smallrye.reactive.messaging.annotations.ConnectorAttribute.Direction.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.concurrent.Flow;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;

import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.spi.Connector;
import org.eclipse.microprofile.reactive.messaging.spi.ConnectorFactory;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.configuration.ChannelNames;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessageProcessor;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessagePublisherProcessor;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.processors.MessageSubscriberProcessor;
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
@ConnectorAttribute(name = "retry-max-backoff", description = "The maximum retry backoff in milliseconds for retrying the subscription of an incoming channel after a failure. The backoff doubles with every consecutive failure up to this maximum, and starts again from retry-backoff once the subscription is healthy: bound, with a pull that completed without error, even without messages", direction = INCOMING, type = "Long", defaultValue = "300000")
@ConnectorAttribute(name = "ack-mode", description = "How received messages are acknowledged: 'sync' completes the acknowledgement once the server has confirmed it, 'async' does not wait for the server (fire-and-forget)", direction = INCOMING, type = "String", defaultValue = "sync")
@ConnectorAttribute(name = "max-inflight", description = "The maximum number of messages published concurrently. The default of 1 stores messages in the order they are sent; a higher value allows concurrent publishing, and messages may then be stored out of order", direction = OUTGOING, type = "int", defaultValue = "1")
@ConnectorAttribute(name = "failure-strategy", description = "What to do with a message the application nacks, or whose payload type cannot be resolved: 'nak' redelivers it, 'term' terminates it, 'fail' naks it and fails the channel. A message that cannot be deserialized is always terminated; with 'fail' it also fails the channel", direction = INCOMING, type = "String", defaultValue = "nak")
@ConnectorAttribute(name = "datasource", description = "The name of the datasource", direction = INCOMING_AND_OUTGOING, type = "String")
@ConnectorAttribute(name = "reply.subject", description = "The subject on which replies are expected when using JetStreamRequestReply. Defaults to the channel subject with '.replies' appended.", direction = OUTGOING, type = "String")
@ConnectorAttribute(name = "reply.route", description = "Whether a message carrying the reply subject of an incoming Request/reply request (for example the result of an @Incoming/@Outgoing method) is published to that reply subject instead of the channel subject. Set it to false on a channel that forwards messages produced from requests rather than replying to them", direction = OUTGOING, type = "boolean", defaultValue = "true")
@ConnectorAttribute(name = "reply.timeout", description = "How long to wait for a reply in milliseconds when using JetStreamRequestReply", direction = OUTGOING, type = "Long", defaultValue = "5000")
@ConnectorAttribute(name = "reply.inactive-threshold", description = "How long NATS keeps an idle request/reply consumer before reclaiming it, in milliseconds", direction = OUTGOING, type = "Long", defaultValue = "60000")
@ConnectorAttribute(name = "reply.idle-heartbeat", description = "How often NATS sends an idle heartbeat to a request/reply consumer, in milliseconds. When three heartbeats in a row are missed, for example because the server removed the reply consumer during a disconnect longer than reply.inactive-threshold, the reply subscription is reset and the next request creates a new reply consumer. 0 disables the heartbeat", direction = OUTGOING, type = "Long", defaultValue = "5000")
@ConnectorAttribute(name = "reply.correlation-id.handler", description = "The @Identifier of the CorrelationIdHandler bean used to generate and parse correlation ids (default 'uuid')", direction = OUTGOING, type = "String")
@ConnectorAttribute(name = "reply.failure.handler", description = "The @Identifier of the ReplyFailureHandler bean used to turn reply payloads into failures", direction = OUTGOING, type = "String")
public class JetStreamConnector implements InboundConnector, OutboundConnector, HealthReporter {
    public static final String CONNECTOR_NAME = "quarkus-jetstream";

    private final Instance<MessagePublisherProcessor> publisherProcessors;
    private final Instance<MessageSubscriberProcessor> subscriberProcessors;

    public JetStreamConnector(@Any Instance<MessagePublisherProcessor> publisherProcessors,
            @Any Instance<MessageSubscriberProcessor> subscriberProcessors) {
        this.publisherProcessors = publisherProcessors;
        this.subscriberProcessors = subscriberProcessors;
    }

    @SuppressWarnings("ReactiveStreamsUnusedPublisher")
    @Override
    public Flow.Publisher<? extends Message<?>> getPublisher(Config config) {
        final var channel = config.getValue(ConnectorFactory.CHANNEL_NAME_ATTRIBUTE, String.class);
        final MessagePublisherProcessor<?> processor = processor(publisherProcessors, channel, "incoming");
        return processor.publisher();
    }

    @Override
    public Flow.Subscriber<? extends Message<?>> getSubscriber(Config config) {
        final var channel = config.getValue(ConnectorFactory.CHANNEL_NAME_ATTRIBUTE, String.class);
        final MessageSubscriberProcessor<?> processor = processor(subscriberProcessors, channel, "outgoing");
        return processor.subscriber();
    }

    @Override
    public HealthReport getReadiness() {
        final HealthReport.HealthReportBuilder builder = HealthReport.builder();
        messageProcessors().forEach(processor -> {
            final var readiness = processor.readiness();
            builder.add(new HealthReport.ChannelInfo(processor.channelConfiguration().name(), readiness.healthy(),
                    readiness.message()));
        });
        return builder.build();
    }

    @Override
    public HealthReport getLiveness() {
        final HealthReport.HealthReportBuilder builder = HealthReport.builder();
        messageProcessors().forEach(processor -> {
            final var liveness = processor.liveness();
            builder.add(new HealthReport.ChannelInfo(processor.channelConfiguration().name(), liveness.healthy(),
                    liveness.message()));
        });
        return builder.build();
    }

    /**
     * The processor bean of a channel. Processor beans are registered at build time for every channel whose
     * {@code connector} attribute is this connector (ADR 0001), so a channel configured only at runtime has none.
     */
    private static <P> P processor(Instance<P> processors, String channel, String direction) {
        final var instance = CDIUtils.getInstanceById(processors, channel);
        if (instance.isUnsatisfied()) {
            final var configuredChannel = ChannelNames.configured(channel);
            throw new IllegalStateException(String.format(
                    "Unknown channel: %s. Channels are discovered at build time from the mp.messaging.%s.%s.connector=%s "
                            + "property, so a channel configured only at runtime (for example through environment variables or "
                            + "a config map) cannot be used. Add the property to application.properties before building the application",
                    channel, direction, configuredChannel, CONNECTOR_NAME));
        }
        return instance.get();
    }

    private Collection<MessageProcessor> messageProcessors() {
        final var processors = new ArrayList<MessageProcessor>();
        publisherProcessors.forEach(processors::add);
        subscriberProcessors.forEach(processors::add);
        return processors;
    }
}
