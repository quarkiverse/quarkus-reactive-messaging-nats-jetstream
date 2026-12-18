package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import static io.restassured.RestAssured.*;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.Readiness;
import io.quarkus.test.QuarkusExtensionTest;
import io.restassured.parsing.Parser;

/**
 * Resetting the reply subscriptions (as on application shutdown) resets every requestor, so it runs in its own
 * application.
 */
class ReplyResetTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, ReplierBean.class, FailReplierBean.class, FailOnFailHandler.class,
                            FixedCorrelationIdHandler.class,
                            ReplyResource.class, StreamConfiguration.class, RetryReplierBean.class,
                            UnreadablePayload.class))
            .withConfigurationResource("application-reply.properties")
            .overrideConfigKey("quarkus.http.test-port", "0");

    @BeforeEach
    void setup() {
        Readiness.awaitReady("requests-reset");
        defaultParser = Parser.JSON;
    }

    @Test
    void resetFailsPendingRepliesAndDeletesReplyConsumer() throws Exception {
        final var result = new CompletableFuture<Map<String, Object>>();
        final var thread = new Thread(() -> {
            try {
                final var response = given().post("/rr/reset").then().extract();
                @SuppressWarnings("unchecked")
                final Map<String, Object> body = response.statusCode() == 500 ? response.as(Map.class)
                        : Map.of("status", response.statusCode(), "body", response.asString());
                result.complete(body);
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
        }, "request-reset");
        thread.start();

        // The request is waiting for its reply (configured timeout 15 s) and its reply consumer exists
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> Integer.valueOf(1).equals(get("/rr/pending").as(Map.class).get("reset")));
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> "1".equals(get("/rr/reply-consumers/rr-reply-requests-reset").asString()));

        // Closing the request/reply emitters resets their reply subscriptions
        given().post("/rr/reset/close").then().statusCode(200);

        // The pending reply fails promptly, well before its timeout, and the reply consumer is deleted
        final var body = result.get(5, TimeUnit.SECONDS);
        assertEquals("IllegalStateException", body.get("exception"), body::toString);
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> "0".equals(get("/rr/reply-consumers/rr-reply-requests-reset").asString()));
        given().get("/rr/pending").then().statusCode(200).body("reset", equalTo(0));
    }

}
