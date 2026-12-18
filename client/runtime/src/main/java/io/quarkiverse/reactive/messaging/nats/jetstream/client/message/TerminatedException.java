package io.quarkiverse.reactive.messaging.nats.jetstream.client.message;

/**
 * The reason of a message terminated by {@link Message#term()}.
 */
public class TerminatedException extends RuntimeException {

    public TerminatedException(String message) {
        super(message);
    }
}
