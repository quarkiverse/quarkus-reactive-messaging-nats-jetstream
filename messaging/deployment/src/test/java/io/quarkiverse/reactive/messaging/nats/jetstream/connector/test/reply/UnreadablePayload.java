package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

/**
 * A payload that serializes but never deserializes: the client terminates it when it is received.
 */
public class UnreadablePayload {

    public String getValue() {
        return "unreadable";
    }

    public void setValue(String value) {
        throw new IllegalStateException("Unreadable payload");
    }
}
