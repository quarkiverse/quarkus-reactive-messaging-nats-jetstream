package io.quarkiverse.reactive.messaging.nats.jetstream.client.consumer;

/**
 * The payload type named by the type header of a received message is not allowed, or cannot be loaded, so its payload
 * cannot be deserialized. Unlike a payload that cannot be deserialized, the message itself may be fine: another
 * receiver, which allows or knows the type, may be able to read it. Handed to a {@link ReceiveFailureHandler}.
 */
public class PayloadTypeException extends RuntimeException {

    public PayloadTypeException(String payloadType) {
        super(String.format("Payload type '%s' of the message type header is not allowed or cannot be loaded; configure "
                + "the payload type of the receive or allow the type with quarkus.messaging.nats.allowed-payload-types",
                payloadType));
    }
}
