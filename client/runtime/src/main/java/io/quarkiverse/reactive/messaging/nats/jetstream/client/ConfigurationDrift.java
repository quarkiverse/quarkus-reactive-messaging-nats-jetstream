package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import io.nats.client.JetStreamApiException;
import lombok.extern.jbosslog.JBossLog;

/**
 * Collects the differences between the configuration of a resource and the resource that already exists on the
 * server, and logs them as one warning. Existing resources are not updated.
 * <p>
 * A setting the configuration leaves out (an empty optional) is never reported, since the server fills in its own
 * default for it.
 */
@JBossLog
final class ConfigurationDrift {
    private static final int STREAM_NOT_FOUND = 10059;
    private static final int CONSUMER_NOT_FOUND = 10014;

    private final String resource;
    private final List<String> differences = new ArrayList<>();

    private ConfigurationDrift(@NonNull String resource) {
        this.resource = resource;
    }

    static @NonNull ConfigurationDrift of(@NonNull String resource) {
        return new ConfigurationDrift(resource);
    }

    /**
     * Compares a setting that always has a configured value.
     */
    @NonNull
    ConfigurationDrift compare(@NonNull String setting, @Nullable Object configured, @Nullable Object actual) {
        if (!equal(configured, actual)) {
            differences.add(String.format("%s (configured: %s, actual: %s)", setting, configured, actual));
        }
        return this;
    }

    /**
     * Compares a setting only when the configuration sets it.
     */
    @NonNull
    ConfigurationDrift compare(@NonNull String setting, @NonNull Optional<?> configured, @Nullable Object actual) {
        return configured.isPresent() ? compare(setting, configured.get(), actual) : this;
    }

    void warnIfDifferent() {
        if (!differences.isEmpty()) {
            log.warnf("%s already exists and differs from its configuration, which is not applied to it: %s", resource,
                    String.join(", ", differences));
        }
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

    private static boolean equal(@Nullable Object configured, @Nullable Object actual) {
        if (configured instanceof Collection<?> configuredItems && actual instanceof Collection<?> actualItems) {
            return new HashSet<>(configuredItems).equals(new HashSet<>(actualItems));
        }
        if (configured instanceof Collection<?> configuredItems && actual == null) {
            return configuredItems.isEmpty();
        }
        if (configured instanceof Duration configuredDuration && actual == null) {
            return configuredDuration.isZero();
        }
        return Objects.equals(configured, actual);
    }
}
