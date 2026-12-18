package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.nats.client.Nats;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * The server removes an ephemeral reply consumer once nothing has listened on its deliver subject for its inactive
 * threshold, which happens when the application is disconnected for longer than that. Without an idle heartbeat the
 * reply subscription is restored on reconnect but its consumer is gone, so every later request times out until a
 * restart. With the idle heartbeat, the missed heartbeats reset the reply subscription and a new request creates a new
 * reply consumer.
 */
class ReplyDisconnectTest {
    private static final String REPLY_CONSUMER_PREFIX = "rr-reply-requests-disconnect";
    private static final DisconnectableNatsServer nats = DisconnectableNatsServer.shared("reply-disconnect");

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, ReplierBean.class, ReplyDisconnectResource.class,
                            DisconnectableNatsServer.class))
            .withConfigurationResource("application-reply-disconnect.properties")
            .overrideConfigKey("quarkus.messaging.nats.connection.servers", nats.url())
            .overrideConfigKey("quarkus.http.test-port", "0");

    @AfterAll
    static void removeNats() {
        nats.remove();
    }

    @Test
    void replyConsumerRemovedDuringDisconnectIsRecreated() throws Exception {
        Readiness.awaitReady();
        await().atMost(Duration.ofSeconds(30))
                .until(() -> "echo:before".equals(request("before")));
        assertThat(replyConsumers()).hasSize(1);

        nats.disconnect();

        // The server removes the reply consumer once its inactive threshold (2 s) has passed without interest
        await().atMost(Duration.ofSeconds(30)).until(() -> replyConsumers().isEmpty());
        Thread.sleep(2000);

        nats.reconnect();

        // A request after reconnecting receives its reply, through a new reply consumer
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500))
                .until(() -> "echo:after".equals(request("after")));
        assertThat(replyConsumers()).hasSize(1);
    }

    private static String request(String value) {
        return given().post("/rrd/" + value).then().extract().asString();
    }

    private static List<String> replyConsumers() throws Exception {
        try (var connection = Nats.connect(nats.directUrl())) {
            return connection.jetStreamManagement().getConsumerNames("rrd").stream()
                    .filter(name -> name.startsWith(REPLY_CONSUMER_PREFIX))
                    .toList();
        }
    }
}
