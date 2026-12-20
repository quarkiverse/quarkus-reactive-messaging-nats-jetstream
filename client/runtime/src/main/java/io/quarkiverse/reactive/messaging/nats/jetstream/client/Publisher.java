package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import org.jspecify.annotations.NonNull;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.message.Message;
import io.smallrye.mutiny.Uni;

/**
 * Represents a publisher capable of publishing messages to specific streams and subjects.
 * This interface defines a single operation for asynchronously publishing messages.
 */
public interface Publisher {

    /**
     * Publishes a message to a specified stream and subject.
     * <p>
     * The message's {@code PublishHeaders} are not changed: generated headers such as the message id are added to a
     * copy, so publishing the same message again stores it again. The message is published to the reply subject of a
     * received request it carries ({@code MessageHeaders}) if there is one, else to the subject of its
     * {@code PublishHeaders} if set, else to the given subject. The connector's outgoing channels with
     * {@code reply.route=false} drop the propagated reply subject before publishing, so their messages go to the
     * {@code PublishHeaders} subject or the channel's subject.
     *
     * @param message the message to be published, must not be null
     * @param stream the name of the target stream, must not be null
     * @param subject the target subject within the stream, must not be null
     * @return a {@link Uni} that resolves to the published {@link Message} upon successful completion
     */
    @NonNull
    <T> Uni<Message<T>> publish(@NonNull Message<T> message, @NonNull String stream, @NonNull String subject);

}
