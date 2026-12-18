package io.quarkiverse.reactive.messaging.nats.jetstream.connector.message;

import java.util.concurrent.CompletionStage;

import org.jspecify.annotations.NonNull;

record IncomingMessageMetadataImpl(
        io.quarkiverse.reactive.messaging.nats.jetstream.client.message.@NonNull Message<?> message)
        implements
            IncomingMessageMetadata {

    @Override
    public @NonNull CompletionStage<Void> term() {
        return message.term();
    }

    @Override
    public @NonNull CompletionStage<Void> term(@NonNull Throwable reason) {
        return message.term(reason);
    }

    @Override
    public @NonNull CompletionStage<Void> inProgress() {
        return message.inProgress();
    }
}
