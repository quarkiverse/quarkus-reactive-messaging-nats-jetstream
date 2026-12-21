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
import io.restassured.filter.log.RequestLoggingFilter;
import io.restassured.filter.log.ResponseLoggingFilter;
import io.restassured.parsing.Parser;

class ReplyTest {

    @RegisterExtension
    static final QuarkusExtensionTest config = new QuarkusExtensionTest().setArchiveProducer(
            () -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(Readiness.class, ReplierBean.class, FailOnFailHandler.class, FixedCorrelationIdHandler.class,
                            ReplyResource.class, StreamConfiguration.class, RetryReplierBean.class))
            .withConfigurationResource("application-reply.properties");

    @BeforeEach
    void setup() {
        // requests-bad (subject not on stream) and requests-missing (stream absent) are deliberately never ready
        Readiness.awaitReady("requests", "requests-2", "requests-slow", "requests-fail", "requests-fh", "replies-in",
                "replies-out", "requests-el", "requests-retry", "retry-in", "retry-replies-out");
        defaultParser = Parser.JSON;
    }

    @Test
    void roundTrip() {
        given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .pathParam("value", "hello")
                .post("/rr/a/{value}")
                .then()
                .statusCode(200)
                .body(equalTo("echo:hello"));

        given().get("/rr/pending").then().statusCode(200).body("a", equalTo(0));
    }

    @Test
    void twoRequestorsOnlyReceiveOwnReplies() throws Exception {
        // Both requestors share the reply subject and both requests are in flight at the same time (the replier holds
        // 'concurrent-' requests back), so each requestor sees both replies and must complete with its own only.
        final var one = CompletableFuture.supplyAsync(
                () -> given().pathParam("value", "concurrent-one").post("/rr/a/{value}").then().extract());
        final var two = CompletableFuture.supplyAsync(
                () -> given().pathParam("value", "concurrent-two").post("/rr/b/{value}").then().extract());

        assertEquals(200, one.get(30, TimeUnit.SECONDS).statusCode());
        assertEquals("echo:concurrent-one", one.get().body().asString());
        assertEquals(200, two.get(30, TimeUnit.SECONDS).statusCode());
        assertEquals("echo:concurrent-two", two.get().body().asString());

        given().get("/rr/pending").then().statusCode(200)
                .body("a", equalTo(0), "b", equalTo(0));
    }

    @Test
    void requestFromEventLoop() {
        given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .pathParam("value", "event-loop")
                .post("/rr/event-loop/{value}")
                .then()
                .statusCode(200)
                .body(equalTo("echo:event-loop"));
    }

    @Test
    void retryAfterTimeoutGetsReply() {
        given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .pathParam("value", "retried")
                .post("/rr/retry/{value}")
                .then()
                .statusCode(200)
                .body(equalTo("echo:retried"));
    }

    @Test
    void unsubscribedRequestIsNotPending() {
        given().post("/rr/unsubscribed").then().statusCode(200).body("pending", equalTo(0));
    }

    @Test
    void timeoutFailsAndLateReplyIsDropped() {
        // Reply subject must be covered so the reply consumer can be created; nobody consumes 'slow'.
        given().pathParam("subject", "slow.replies").post("/rr/add-subject/{subject}").then().statusCode(200);

        final var response = given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .pathParam("value", "slow-1")
                .post("/rr/slow/{value}")
                .then()
                .statusCode(500)
                .extract();

        @SuppressWarnings("unchecked")
        final Map<String, Object> body = response.as(Map.class);
        assertEquals("TimeoutException", body.get("exception"));
        final var correlationId = (String) body.get("correlationId");
        assertNotNull(correlationId);
        assertFalse(correlationId.isBlank());

        // Pending entry removed on timeout (guards the leak fix).
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> (Integer) get("/rr/pending").as(Map.class).get("slow") == 0);

        // A late reply for the timed-out correlation id must be discarded without error.
        given().pathParam("id", correlationId).post("/rr/late/{id}").then().statusCode(200);
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> (Integer) get("/rr/pending").as(Map.class).get("slow") == 0);

        // The requestor is still usable afterwards.
        given().pathParam("value", "slow-2").post("/rr/slow/{value}").then().statusCode(500)
                .body("exception", equalTo("TimeoutException"));
    }

    @Test
    void publishFailurePropagates() {
        // Reply subject covered, request subject not: consumer creation succeeds, the publish must fail.
        given().pathParam("subject", "bad.replies").post("/rr/add-subject/{subject}").then().statusCode(200);

        given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .post("/rr/bad")
                .then()
                .statusCode(500)
                .body("exception", equalTo("PublishException"));
    }

    @Test
    void succeedsOnceReplySubjectIsCovered() {
        // Reply subject not covered yet: the request is published but no reply can ever arrive, so it times out.
        given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .post("/rr/fail")
                .then()
                .statusCode(500)
                .body("exception", equalTo("TimeoutException"));

        // Extend stream coverage, then the next request must succeed.
        given().pathParam("subject", "fail.replies").post("/rr/add-subject/{subject}").then().statusCode(200);

        given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .post("/rr/fail")
                .then()
                .statusCode(200)
                .body(equalTo("echo:hello-fail"));
    }

    @Test
    void reSubscribesAfterInitialSubscriptionFailure() throws Exception {
        // Stream does not exist yet: the first request must fail with a subscription error.
        given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .post("/rr/missing")
                .then()
                .statusCode(500)
                .body("exception", equalTo("ConsumerManagementException"));

        // Create the stream, then the next request must re-subscribe and complete once a reply arrives.
        given().post("/rr/add-stream-missing").then().statusCode(200);

        final var result = new java.util.concurrent.CompletableFuture<String>();
        final var thread = new Thread(() -> {
            try {
                final var response = given().post("/rr/missing").then().extract();
                if (response.statusCode() == 200) {
                    result.complete(response.body().asString());
                } else {
                    result.completeExceptionally(new AssertionError("expected 200 but was " + response.statusCode() + ": "
                            + response.asString()));
                }
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
        }, "request-missing");
        thread.start();

        // The request is in flight (re-subscribed and waiting for a reply): publish the matching reply out-of-band.
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> Integer.valueOf(1).equals(get("/rr/pending").as(Map.class).get("missing")));
        given().pathParam("id", FixedCorrelationIdHandler.ID).post("/rr/reply-missing/{id}").then().statusCode(200);

        assertEquals("echo:hello-missing", result.get(5, TimeUnit.SECONDS));
    }

    @Test
    void failureHandlerPropagatesAndPendingIsCleared() {
        given().filters(new RequestLoggingFilter(), new ResponseLoggingFilter())
                .pathParam("value", "please FAIL now")
                .post("/rr/fh/{value}")
                .then()
                .statusCode(500)
                .body("exception", equalTo("IllegalStateException"));

        given().get("/rr/pending").then().statusCode(200).body("fh", equalTo(0));
    }

}
