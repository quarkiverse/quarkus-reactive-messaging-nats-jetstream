package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.reactive.messaging.Channel;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.Client;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Metadata;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.PublishHeaders;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply.RequestReply;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply.RequestReplyFactory;
import io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply.TimeoutException;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;

@ApplicationScoped
@Path("/rr")
public class ReplyResource {

    // Outer safety cap for awaiting a reply. Kept comfortably above every configured reply.timeout (max is the
    // 8s 'missing' requestor) so a slow-but-valid reply completes before this await can preempt it.
    private static final Duration BOUND = Duration.ofSeconds(20);

    @Inject
    @Channel("requests")
    RequestReply<String, String> requestorA;

    @Inject
    @Channel("requests-2")
    RequestReply<String, String> requestorB;

    @Inject
    @Channel("requests-slow")
    RequestReply<String, String> requestorSlow;

    @Inject
    @Channel("requests-bad")
    RequestReply<String, String> requestorBad;

    @Inject
    @Channel("requests-fail")
    RequestReply<String, String> requestorFail;

    @Inject
    @Channel("requests-fh")
    RequestReply<String, String> requestorFh;

    @Inject
    @Channel("requests-missing")
    RequestReply<String, String> requestorMissing;

    @Inject
    @Channel("requests.dotted")
    RequestReply<String, String> requestorDotted;

    @Inject
    @Channel("requests-reactive")
    RequestReply<String, String> requestorReactive;

    @Inject
    @Channel("requests-concurrent")
    RequestReply<String, String> requestorConcurrent;

    @Inject
    @Channel("requests-lazy")
    RequestReply<String, String> requestorLazy;

    @Inject
    @Channel("requests-retry")
    RequestReply<String, String> requestorRetry;

    @Inject
    @Channel("requests-reset")
    RequestReply<String, String> requestorReset;

    @Inject
    RetryReplierBean retryReplier;

    @Inject
    @Any
    RequestReplyFactory requestReplyFactory;

    @Inject
    Client client;

    @POST
    @Path("/a/{value}")
    public Object a(@PathParam("value") final String value) {
        return invoke(requestorA, value);
    }

    @POST
    @Path("/b/{value}")
    public Object b(@PathParam("value") final String value) {
        return invoke(requestorB, value);
    }

    @POST
    @Path("/slow/{value}")
    public Object slow(@PathParam("value") final String value) {
        return invoke(requestorSlow, value);
    }

    @POST
    @Path("/bad")
    public Object bad() {
        return invoke(requestorBad, "x");
    }

    @POST
    @Path("/fail")
    public Object fail() {
        return invoke(requestorFail, "hello-fail");
    }

    @POST
    @Path("/missing")
    public Object missing() {
        return invoke(requestorMissing, "hello-missing");
    }

    @POST
    @Path("/fh/{value}")
    public Object fh(@PathParam("value") final String value) {
        return invoke(requestorFh, value);
    }

    @POST
    @Path("/dotted/{value}")
    public Object dotted(@PathParam("value") final String value) {
        return invoke(requestorDotted, value);
    }

    /**
     * Returns a {@link Uni}, so the endpoint and the first request of its requestor run on the event loop.
     */
    @POST
    @Path("/reactive/{value}")
    public Uni<String> reactive(@PathParam("value") final String value) {
        return requestorReactive.request(value);
    }

    /**
     * Sends concurrent first requests and returns the replies together with the number of reply consumers created.
     */
    @POST
    @Path("/concurrent/{count}")
    public Map<String, Object> concurrent(@PathParam("count") final int count) {
        final var requests = IntStream.range(0, count)
                .mapToObj(i -> requestorConcurrent.request("c" + i)
                        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool()))
                .toList();
        final List<String> replies = Uni.join().all(requests).andFailFast().await().atMost(BOUND);
        final var body = new LinkedHashMap<String, Object>();
        body.put("replies", replies.size());
        body.put("consumers", replyConsumers("rr-reply-requests-concurrent"));
        return body;
    }

    /**
     * Creates a request that is never subscribed to and returns the number of pending replies afterwards.
     */
    @POST
    @Path("/unsubscribed")
    public int unsubscribed() {
        requestorLazy.request("never-sent");
        return requestorLazy.getPendingReplies().size();
    }

    @GET
    @Path("/pending-modifiable")
    public boolean pendingModifiable() {
        try {
            requestorLazy.getPendingReplies().clear();
            return true;
        } catch (UnsupportedOperationException e) {
            return false;
        }
    }

    @POST
    @Path("/retry/{value}")
    public Object retry(@PathParam("value") final String value) {
        try {
            return requestorRetry.request(value)
                    .onFailure(TimeoutException.class).retry().atMost(1)
                    .await().atMost(BOUND);
        } catch (RuntimeException e) {
            return Response.serverError().entity(e.getClass().getSimpleName() + ": " + e.getMessage()).build();
        }
    }

    @GET
    @Path("/retry/correlation-ids")
    public List<String> retryCorrelationIds() {
        return retryReplier.correlationIds();
    }

    @POST
    @Path("/reset")
    public Object reset() {
        return invoke(requestorReset, "hello-reset");
    }

    @POST
    @Path("/reset/break")
    public Response breakReset() {
        final var headers = PublishHeaders.of();
        headers.setCorrelationId(FixedCorrelationIdHandler.ID);
        client.publish(Message.of(new UnreadablePayload(), Metadata.of(headers)), "rr", "reset.replies").await().atMost(BOUND);
        return Response.ok().build();
    }

    @POST
    @Path("/reset/reply")
    public Response replyReset() {
        final var headers = PublishHeaders.of();
        headers.setCorrelationId(FixedCorrelationIdHandler.ID);
        headers.setPayloadType(String.class);
        client.publish(Message.of("echo:hello-reset", Metadata.of(headers)), "rr", "reset.replies").await().atMost(BOUND);
        return Response.ok().build();
    }

    /**
     * Closes the request/reply emitters as on application shutdown, which resets their reply subscriptions.
     */
    @POST
    @Path("/reset/close")
    public Response closeRequestReplies() {
        requestReplyFactory.close();
        return Response.ok().build();
    }

    @GET
    @Path("/reply-consumers/{prefix}")
    public long replyConsumers(@PathParam("prefix") final String prefix) {
        return client.consumerManagement("rr").consumers()
                .filter(consumer -> consumer.name().startsWith(prefix))
                .collect().asList().await().atMost(BOUND).size();
    }

    @GET
    @Path("/pending")
    public Map<String, Integer> pending() {
        final var map = new LinkedHashMap<String, Integer>();
        map.put("a", requestorA.getPendingReplies().size());
        map.put("b", requestorB.getPendingReplies().size());
        map.put("slow", requestorSlow.getPendingReplies().size());
        map.put("fh", requestorFh.getPendingReplies().size());
        map.put("missing", requestorMissing.getPendingReplies().size());
        map.put("reset", requestorReset.getPendingReplies().size());
        return map;
    }

    @POST
    @Path("/add-subject/{subject}")
    public Response addSubject(@PathParam("subject") final String subject) {
        final var stream = client.streamManagement()
                .addSubject("rr", subject).await()
                .atMost(BOUND);
        return Response.ok(stream).build();
    }

    @POST
    @Path("/add-stream-missing")
    public Response addStreamMissing() {
        final var configuration = new StreamConfiguration();
        client.streamManagement().addIfAbsent(configuration).await()
                .atMost(BOUND);
        return Response.ok().build();
    }

    @POST
    @Path("/reply-missing/{id}")
    public Response replyMissing(@PathParam("id") final String id) {
        final var headers = PublishHeaders.of();
        headers.setCorrelationId(id);
        headers.setPayloadType(String.class);
        client
                .publish(Message.of("echo:hello-missing",
                        Metadata.of(headers)), "missing",
                        "missing.replies")
                .await().atMost(BOUND);
        return Response.ok().build();
    }

    @POST
    @Path("/late/{id}")
    public Response late(@PathParam("id") final String id) {
        final var headers = PublishHeaders.of();
        headers.setCorrelationId(id);
        headers.setPayloadType(String.class);
        client
                .publish(Message.of("late-reply",
                        Metadata.of(headers)), "rr", "slow.replies")
                .await().atMost(BOUND);
        return Response.ok().build();
    }

    private Object invoke(final RequestReply<String, String> requestor, final String value) {
        try {
            return requestor.request(value).await().atMost(BOUND);
        } catch (RuntimeException e) {
            final var body = new LinkedHashMap<String, Object>();
            body.put("exception", e.getClass().getSimpleName());
            body.put("message", String.valueOf(e.getMessage()));
            if (e instanceof TimeoutException timeout) {
                body.put("correlationId", timeout.getCorrelationId());
            }
            return Response.serverError().entity(body).build();
        }
    }

}
