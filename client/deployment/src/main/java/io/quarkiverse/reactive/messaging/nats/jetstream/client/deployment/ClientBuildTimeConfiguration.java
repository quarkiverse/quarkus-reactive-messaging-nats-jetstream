package io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment;

import java.util.List;
import java.util.Optional;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Build-time configuration interface for JetStream messaging in the Quarkus framework.
 * This interface defines configuration properties for the NATS JetStream messaging extension,
 * which are applied during the build phase of the application. The settings specified here
 * determine aspects of how messages are serialized and deserialized in the application.
 * Configuration properties are prefixed with {@code quarkus.messaging.nats}.
 */
@ConfigMapping(prefix = "quarkus.messaging.nats")
@ConfigRoot(phase = ConfigPhase.BUILD_TIME)
public interface ClientBuildTimeConfiguration {

    /**
     * The fully-qualified class name of the serializer implementation used for message serialization
     * and deserialization. The class must implement
     * {@code io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Serializer}.
     * The default is
     * {@code io.quarkiverse.reactive.messaging.nats.jetstream.client.message.JacksonSerializer}.
     *
     * @return the fully-qualified class name of the serializer implementation.
     */
    @WithDefault("io.quarkiverse.reactive.messaging.nats.jetstream.client.message.JacksonSerializer")
    String serializer();

    /**
     * Payload types, besides the JDK value and collection types and the application's classes, that a received message
     * may name in its {@code message.type} header. The packages of application classes are allowed with their
     * subpackages when they have at least two segments ({@code com.acme.*}); in a shallower package only the
     * application classes themselves are. Payload classes from other modules or libraries must be listed here. The
     * header is only used when no payload type is given for the receive (such as the {@code payload-type} of an
     * incoming channel). A message naming any other type is not delivered: an incoming channel applies its
     * {@code failure-strategy} to it ({@code nak} by default), and the {@code Client} API terminates it. Each entry is
     * a fully-qualified class name, or a package name followed by {@code .*} to allow that package and its
     * subpackages.
     *
     * @return the allowed payload class names and package wildcards
     */
    Optional<List<String>> allowedPayloadTypes();

    /**
     * Dev Services configuration.
     */
    JetStreamDevServicesBuildTimeConfiguration devservices();
}
