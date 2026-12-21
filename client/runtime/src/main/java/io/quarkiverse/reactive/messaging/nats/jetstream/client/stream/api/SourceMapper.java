package io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.api;

import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

@Mapper(uses = { OptionalMapper.class, ExternalMapper.class, SubjectTransformMapper.class,
        ErrorMapper.class }, nullValueIterableMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
interface SourceMapper {

    SourceImpl map(io.nats.client.api.SourceInfo sourceInfo);

}
