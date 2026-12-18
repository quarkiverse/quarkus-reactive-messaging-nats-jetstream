package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.util.regex.Pattern;

import jakarta.annotation.Priority;

import io.smallrye.config.ConfigSourceInterceptor;
import io.smallrye.config.ConfigSourceInterceptorContext;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.Priorities;

/**
 * Supplies the defaults of resource configuration values that depend on other parts of the configuration, so they
 * need not be repeated:
 * <ul>
 * <li>the {@code name} of a stream or consumer, and the {@code bucket-name} of a key-value store or object store,
 * default to the configuration key: {@code quarkus.messaging.nats.streams.orders.name} defaults to {@code orders};</li>
 * <li>the {@code name} and {@code source-name} of a mirror or source are the same thing in NATS, so each defaults to the
 * other.</li>
 * </ul>
 * Applies to the default datasource and to every named datasource. It runs before
 * {@link JetStreamDefaultDatasourceAliasInterceptor}, so a value configured under
 * {@code quarkus.messaging.nats.default.*} still wins over the default.
 */
@Priority(Priorities.LIBRARY + 700)
public class JetStreamConfigurationDefaultsInterceptor implements ConfigSourceInterceptor {
    private static final String SEGMENT = "(?:\"[^\"]*\"|[^.\"\\[\\]]+)";
    private static final String DATASOURCE = "quarkus\\.messaging\\.nats\\.(?:data-sources\\." + SEGMENT + "\\.)?";
    private static final Pattern RESOURCE_NAME = Pattern.compile(DATASOURCE
            + "(?:(?:streams|consumers)\\.(?<named>" + SEGMENT + ")\\.name"
            + "|(?:key-values|object-stores)\\.(?<bucket>" + SEGMENT + ")\\.bucket-name)");
    private static final Pattern SOURCE_NAME = Pattern.compile(
            "(?<prefix>" + DATASOURCE + "(?:streams|key-values)\\." + SEGMENT + "\\.(?:mirror|sources\\[\\d+]))\\."
                    + "(?<property>name|source-name)");

    @Override
    public ConfigValue getValue(final ConfigSourceInterceptorContext context, final String name) {
        final var value = context.proceed(name);
        if (value != null || !name.startsWith("quarkus.messaging.nats.")) {
            return value;
        }
        final var sourceName = SOURCE_NAME.matcher(name);
        if (sourceName.matches()) {
            final var other = sourceName.group("property").equals("name") ? "source-name" : "name";
            final var otherValue = context.proceed(sourceName.group("prefix") + "." + other);
            if (otherValue != null) {
                return otherValue.withName(name);
            }
        }
        final var resourceName = RESOURCE_NAME.matcher(name);
        if (resourceName.matches()) {
            final var key = resourceName.group("named") != null ? resourceName.group("named")
                    : resourceName.group("bucket");
            return ConfigValue.builder()
                    .withName(name)
                    .withValue(unquote(key))
                    .withRawValue(unquote(key))
                    .withConfigSourceName(JetStreamConfigurationDefaultsInterceptor.class.getSimpleName())
                    .build();
        }
        return null;
    }

    private static String unquote(String key) {
        return key.length() >= 2 && key.startsWith("\"") && key.endsWith("\"") ? key.substring(1, key.length() - 1) : key;
    }
}
