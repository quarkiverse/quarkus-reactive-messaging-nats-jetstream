package io.quarkiverse.reactive.messaging.nats.jetstream.connector.test.reply;

import java.time.Duration;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.reactive.messaging.Channel;

import io.quarkiverse.reactive.messaging.nats.jetstream.connector.reply.RequestReply;

@ApplicationScoped
@Path("/rrd")
public class ReplyDisconnectResource {

    @Inject
    @Channel("requests-disconnect")
    RequestReply<String, String> requestor;

    @POST
    @Path("/{value}")
    public Response request(@PathParam("value") final String value) {
        try {
            return Response.ok(requestor.request(value).await().atMost(Duration.ofSeconds(10))).build();
        } catch (RuntimeException e) {
            return Response.serverError().entity(e.getClass().getSimpleName() + ": " + e.getMessage()).build();
        }
    }
}
