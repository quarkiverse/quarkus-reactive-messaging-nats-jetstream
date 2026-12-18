package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import org.jspecify.annotations.NonNull;

import io.nats.client.JetStreamApiException;

/**
 * Classifies the JetStream API errors of failed management calls.
 */
final class ApiErrors {
    private static final int STREAM_NOT_FOUND = 10059;
    private static final int CONSUMER_NOT_FOUND = 10014;

    private ApiErrors() {
    }

    /**
     * Whether the failure means the stream (or the bucket backed by it) does not exist.
     */
    static boolean isStreamNotFound(@NonNull Throwable failure) {
        return apiErrorCode(failure) == STREAM_NOT_FOUND;
    }

    /**
     * Whether the failure means the consumer does not exist, while its stream does.
     */
    static boolean isConsumerNotFound(@NonNull Throwable failure) {
        return apiErrorCode(failure) == CONSUMER_NOT_FOUND;
    }

    /**
     * The API error code of the failure, which may be wrapped (as by {@code Unchecked}), or -1 if it has none.
     */
    private static int apiErrorCode(@NonNull Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof JetStreamApiException e) {
                return e.getApiErrorCode();
            }
        }
        return -1;
    }
}
