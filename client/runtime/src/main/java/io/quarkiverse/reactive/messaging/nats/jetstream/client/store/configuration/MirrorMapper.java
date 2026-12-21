package io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueMappingStrategy;
import org.mapstruct.factory.Mappers;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.Mirror;

@Mapper(uses = { ExternalMapper.class, ConsumerSourceMapper.class, SubjectTransformMapper.class,
        OptionalMapper.class }, nullValueIterableMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
interface MirrorMapper {

    @Mapping(target = "startSequence", source = "startSeq")
    io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.MirrorImpl map(
            io.nats.client.api.Mirror source);

    default io.nats.client.api.Mirror map(Mirror source) {
        if (source == null) {
            return null;
        }
        final var externalMapper = Mappers.getMapper(ExternalMapper.class);
        final var subjectTransformMapper = Mappers.getMapper(SubjectTransformMapper.class);
        return io.nats.client.api.Mirror.builder()
                .name(source.name())
                .startSeq(source.startSequence())
                .startTime(source.startTime().orElse(null))
                .filterSubject(source.filterSubject().orElse(null))
                .external(source.external().map(externalMapper::map).orElse(null))
                .subjectTransforms(source.subjectTransforms().stream().map(subjectTransformMapper::map).toList())
                .consumerSource(source.consumerSource()
                        .map(consumerSource -> new io.nats.client.api.ConsumerSource(consumerSource.name(),
                                consumerSource.deliverSubject()))
                        .orElse(null))
                .build();
    }

    @Mapping(target = "sourceName", expression = "java(source.sourceName())")
    @Mapping(target = "name", expression = "java(source.name())")
    @Mapping(target = "startSequence", expression = "java(source.startSequence())")
    @Mapping(target = "startTime", expression = "java(source.startTime())")
    @Mapping(target = "filterSubject", expression = "java(source.filterSubject())")
    @Mapping(target = "external", expression = "java(source.external())")
    @Mapping(target = "subjectTransforms", expression = "java(source.subjectTransforms())")
    @Mapping(target = "consumerSource", expression = "java(source.consumerSource())")
    MirrorImpl to(Mirror source);
}
