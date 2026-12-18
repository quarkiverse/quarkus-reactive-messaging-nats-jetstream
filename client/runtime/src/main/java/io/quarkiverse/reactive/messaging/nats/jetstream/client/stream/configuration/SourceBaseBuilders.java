package io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import org.mapstruct.factory.Mappers;

import io.nats.client.api.SourceBase;

/**
 * Fills a NATS mirror or source builder. {@link Mirror} and {@link Source} carry the same fields but share no type, and
 * MapStruct cannot see the setters of the NATS builders, so both mappers use this.
 */
final class SourceBaseBuilders {

    private SourceBaseBuilders() {
    }

    static <B extends SourceBase.SourceBaseBuilder<B>> B fill(B builder,
            String name,
            long startSequence,
            Optional<ZonedDateTime> startTime,
            Optional<String> filterSubject,
            Optional<External> external,
            List<SubjectTransform> subjectTransforms,
            Optional<ConsumerSource> consumerSource) {
        final var externalMapper = Mappers.getMapper(ExternalMapper.class);
        final var subjectTransformMapper = Mappers.getMapper(SubjectTransformMapper.class);
        final var consumerSourceMapper = Mappers.getMapper(ConsumerSourceMapper.class);
        return builder.name(name)
                .startSeq(startSequence)
                .startTime(startTime.orElse(null))
                .filterSubject(filterSubject.orElse(null))
                .external(external.map(externalMapper::map).orElse(null))
                .subjectTransforms(subjectTransforms.stream().map(subjectTransformMapper::map).toList())
                .consumerSource(consumerSource.map(consumerSourceMapper::map).orElse(null));
    }
}
