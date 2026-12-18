package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

public interface ErrorListener extends io.nats.client.ErrorListener {

    static ErrorListener of() {
        return new ErrorListenerImpl();
    }

    /**
     * Adapts an {@link io.nats.client.ErrorListener}, such as an application's error listener bean.
     *
     * @param listener the listener receiving the errors
     * @return the listener itself when it already is an {@link ErrorListener}, or one forwarding every error to it
     */
    static ErrorListener of(io.nats.client.ErrorListener listener) {
        if (listener instanceof ErrorListener errorListener) {
            return errorListener;
        }
        return new ErrorListenerAdapter(listener);
    }
}
