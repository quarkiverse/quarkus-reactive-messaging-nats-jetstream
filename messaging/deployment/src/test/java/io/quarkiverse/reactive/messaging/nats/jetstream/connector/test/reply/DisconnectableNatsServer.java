package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * A NATS server that the application reaches through a TCP proxy, so a test can cut the application's connection
 * while the server keeps running, as in a network partition. While disconnected, the proxy closes every connection
 * and refuses new ones, so the server sees the client leave and the client keeps trying to reconnect.
 * <p>
 * The test class is loaded by more than one class loader, so the server and the proxy are shared through system
 * properties (holding JDK types only) to make sure the application and the test use the same ones.
 */
public final class DisconnectableNatsServer {
    private static final int NATS_PORT = 4222;

    private final String key;

    private DisconnectableNatsServer(String key) {
        this.key = key;
    }

    public static synchronized DisconnectableNatsServer shared(String key) {
        final var server = new DisconnectableNatsServer(key);
        if (System.getProperty(server.idProperty()) == null) {
            @SuppressWarnings("resource")
            final var container = new GenericContainer<>(DockerImageName.parse("nats:2.15"))
                    .withExposedPorts(NATS_PORT)
                    .withCommand("--jetstream")
                    .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
            container.start();
            final var proxy = new Proxy(container.getHost(), container.getMappedPort(NATS_PORT));
            System.setProperty(server.idProperty(), container.getContainerId());
            System.setProperty(server.portProperty(), String.valueOf(proxy.port()));
            System.setProperty(server.directUrlProperty(),
                    "nats://" + container.getHost() + ":" + container.getMappedPort(NATS_PORT));
            System.getProperties().put(server.connectedProperty(), proxy.connected);
        }
        return server;
    }

    /**
     * @return the url of the proxy, for the application
     */
    public String url() {
        return "nats://localhost:" + System.getProperty(portProperty());
    }

    /**
     * @return the url of the server itself, which stays reachable while the application is disconnected
     */
    public String directUrl() {
        return System.getProperty(directUrlProperty());
    }

    /**
     * Closes the application's connections and refuses new ones until {@link #reconnect()}.
     */
    public void disconnect() {
        connected().set(false);
    }

    public void reconnect() {
        connected().set(true);
    }

    public synchronized void remove() {
        final var id = System.getProperty(idProperty());
        if (id != null) {
            disconnect();
            DockerClientFactory.instance().client().removeContainerCmd(id).withForce(true).exec();
            System.clearProperty(idProperty());
            System.clearProperty(portProperty());
            System.clearProperty(directUrlProperty());
            System.getProperties().remove(connectedProperty());
        }
    }

    private AtomicBoolean connected() {
        return (AtomicBoolean) System.getProperties().get(connectedProperty());
    }

    private String idProperty() {
        return "test.nats." + key + ".id";
    }

    private String portProperty() {
        return "test.nats." + key + ".port";
    }

    private String directUrlProperty() {
        return "test.nats." + key + ".direct-url";
    }

    private String connectedProperty() {
        return "test.nats." + key + ".connected";
    }

    /**
     * Forwards each accepted connection to the server. While {@link #connected} is false, open connections are closed
     * and new ones are closed as soon as they are accepted.
     */
    private static final class Proxy {
        private final String host;
        private final int targetPort;
        private final ServerSocket serverSocket;
        private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
        private final AtomicBoolean connected = new AtomicBoolean(true);

        Proxy(String host, int targetPort) {
            this.host = host;
            this.targetPort = targetPort;
            try {
                this.serverSocket = new ServerSocket(0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            daemon("nats-proxy-accept", this::accept);
            daemon("nats-proxy-watch", this::watch);
        }

        int port() {
            return serverSocket.getLocalPort();
        }

        private void accept() {
            while (!serverSocket.isClosed()) {
                try {
                    final var client = serverSocket.accept();
                    if (!connected.get()) {
                        closeQuietly(client);
                        continue;
                    }
                    final var server = new Socket(host, targetPort);
                    sockets.add(client);
                    sockets.add(server);
                    daemon("nats-proxy-up", () -> pipe(client, server));
                    daemon("nats-proxy-down", () -> pipe(server, client));
                } catch (IOException e) {
                    // keep accepting
                }
            }
        }

        private void watch() {
            while (true) {
                if (!connected.get()) {
                    sockets.forEach(Proxy::closeQuietly);
                    sockets.clear();
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }

        private void pipe(Socket from, Socket to) {
            final var buffer = new byte[8192];
            try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    out.flush();
                }
            } catch (IOException e) {
                // connection closed
            } finally {
                closeQuietly(from);
                closeQuietly(to);
                sockets.remove(from);
                sockets.remove(to);
            }
        }

        private static void closeQuietly(Socket socket) {
            try {
                socket.close();
            } catch (IOException e) {
                // already closed
            }
        }

        private static void daemon(String name, Runnable runnable) {
            final var thread = new Thread(runnable, name);
            thread.setDaemon(true);
            thread.start();
        }
    }
}
