package io.quarkiverse.reactive.messaging.nats.jetstream.client.connection;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.nats.client.Connection;
import io.nats.client.JetStreamOptions;
import io.nats.client.KeyValueOptions;

class NativeConnectionDelegateTest {
    private final List<String> calls = new ArrayList<>();
    private final NativeConnection connection = NativeConnection.of((Connection) Proxy.newProxyInstance(
            Connection.class.getClassLoader(), new Class<?>[] { Connection.class },
            (proxy, method, args) -> {
                calls.add(method.getName() + (args == null ? List.of() : Arrays.asList(args)));
                return switch (method.getName()) {
                    case "outgoingPendingMessageCount" -> 3L;
                    case "outgoingPendingBytes" -> 1024L;
                    default -> null;
                };
            }));

    @Test
    void jetStreamManagementForwardsOptions() throws Exception {
        final var options = JetStreamOptions.builder().build();

        connection.jetStreamManagement(options);

        assertThat(calls).containsExactly("jetStreamManagement" + List.of(options));
    }

    @Test
    void keyValueManagementForwardsOptions() throws Exception {
        final var options = KeyValueOptions.builder().build();

        connection.keyValueManagement(options);

        assertThat(calls).containsExactly("keyValueManagement" + List.of(options));
    }

    @Test
    void outgoingPendingBytesForwardsToPendingBytes() {
        assertThat(connection.outgoingPendingBytes()).isEqualTo(1024L);
        assertThat(connection.outgoingPendingMessageCount()).isEqualTo(3L);
    }
}
