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
