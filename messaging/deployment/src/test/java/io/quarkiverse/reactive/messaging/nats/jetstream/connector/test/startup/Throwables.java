package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.startup;

import java.util.ArrayList;
import java.util.List;

final class Throwables {

    private Throwables() {
    }

    /**
     * The messages of a failure, its causes and their suppressed failures.
     */
    static List<String> messages(Throwable failure) {
        final var messages = new ArrayList<String>();
        collect(failure, messages, 0);
        return messages;
    }

    private static void collect(Throwable failure, List<String> messages, int depth) {
        if (failure == null || depth > 20) {
            return;
        }
        messages.add(String.valueOf(failure.getMessage()));
        for (Throwable suppressed : failure.getSuppressed()) {
            collect(suppressed, messages, depth + 1);
        }
        collect(failure.getCause(), messages, depth + 1);
    }
}
