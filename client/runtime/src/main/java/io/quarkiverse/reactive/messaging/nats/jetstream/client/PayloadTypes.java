package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.NonNull;

/**
 * Resolves the payload class named by a received message's payload type header, for receives that are not given a
 * payload class. Whoever can publish to a subject controls that header, so only allowed classes are resolved: a fixed
 * set of JDK value and collection types, and the classes and packages given (the application's classes and packages and
 * {@code quarkus.messaging.nats.allowed-payload-types}). An entry ending in {@code .*} allows a package and its
 * subpackages; any other entry allows the class of that name.
 */
final class PayloadTypes {
    private static final Set<String> JDK_TYPES = Set.of(
            String.class.getName(),
            Boolean.class.getName(),
            Byte.class.getName(),
            Short.class.getName(),
            Integer.class.getName(),
            Long.class.getName(),
            Float.class.getName(),
            Double.class.getName(),
            Character.class.getName(),
            java.math.BigDecimal.class.getName(),
            java.math.BigInteger.class.getName(),
            java.util.UUID.class.getName(),
            java.util.ArrayList.class.getName(),
            java.util.LinkedList.class.getName(),
            java.util.HashMap.class.getName(),
            java.util.LinkedHashMap.class.getName(),
            java.util.TreeMap.class.getName(),
            java.util.HashSet.class.getName(),
            java.util.LinkedHashSet.class.getName(),
            java.util.TreeSet.class.getName());
    private static final String PACKAGE_WILDCARD = ".*";

    private final List<String> classes;
    private final List<String> packages;

    private PayloadTypes(@NonNull Collection<String> allowed) {
        this.classes = allowed.stream().filter(entry -> !entry.endsWith(PACKAGE_WILDCARD)).toList();
        this.packages = allowed.stream().filter(entry -> entry.endsWith(PACKAGE_WILDCARD))
                .map(entry -> entry.substring(0, entry.length() - PACKAGE_WILDCARD.length()))
                .filter(entry -> !entry.isEmpty())
                .toList();
    }

    /**
     * @param allowed the allowed class names and package wildcards ({@code com.acme.*}) on top of the JDK types
     */
    static @NonNull PayloadTypes of(@NonNull Collection<String> allowed) {
        return new PayloadTypes(allowed);
    }

    /**
     * Resolves the class of the given name if it is allowed and can be loaded.
     *
     * @return the class, or empty when it is not allowed or cannot be loaded
     */
    @SuppressWarnings("unchecked")
    <T> @NonNull Optional<Class<T>> resolve(@NonNull String className) {
        if (!allows(className)) {
            return Optional.empty();
        }
        try {
            return Optional.of((Class<T>) Class.forName(className, false, classLoader()));
        } catch (ClassNotFoundException | LinkageError e) {
            return Optional.empty();
        }
    }

    private boolean allows(@NonNull String className) {
        return JDK_TYPES.contains(className)
                || classes.contains(className)
                || packages.stream().anyMatch(packageName -> className.startsWith(packageName + "."));
    }

    private static ClassLoader classLoader() {
        final var classLoader = Thread.currentThread().getContextClassLoader();
        return classLoader != null ? classLoader : PayloadTypes.class.getClassLoader();
    }
}
