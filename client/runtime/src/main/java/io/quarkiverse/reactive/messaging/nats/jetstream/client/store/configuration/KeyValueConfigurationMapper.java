package io.quarkiverse.reactive.messaging.nats.jetstream.client.store.configuration;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.factory.Mappers;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.MirrorMapper;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.OptionalMapper;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.PlacementMapper;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.RepublishMapper;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.stream.configuration.SourceMapper;

/**
 * Maps key-value store configuration with the stream configuration mappers for its mirror, sources, placement and
 * republish.
 */
@Mapper(uses = { OptionalMapper.class, MirrorMapper.class, SourceMapper.class,
        RepublishMapper.class }, imports = PlacementMapper.class)
interface KeyValueConfigurationMapper {

    @Mapping(target = "compression", source = "compressed")
    @Mapping(target = "metadata", expression = "java(java.util.Optional.ofNullable(configuration.getMetadata()).orElseGet(java.util.Map::of))")
    @Mapping(target = "placement", expression = "java(placement(configuration.getPlacement()))")
    KeyValueConfigurationImpl map(io.nats.client.api.KeyValueConfiguration configuration);

    @Mapping(target = "name", expression = "java(configuration.bucketName())")
    @Mapping(target = "description", expression = "java(configuration.description().orElse(null))")
    @Mapping(target = "maxHistoryPerKey", expression = "java(configuration.maxHistoryPerKey())")
    @Mapping(target = "maxBucketSize", expression = "java(configuration.maxBucketSize().orElse(-1L))")
    @Mapping(target = "maxValueSize", expression = "java(configuration.maximumValueSize().map(Integer::longValue).orElse(-1L))")
    @Mapping(target = "maximumValueSize", ignore = true)
    @Mapping(target = "ttl", expression = "java(configuration.ttl().orElse(null))")
    @Mapping(target = "storageType", expression = "java(map(configuration.storageType()))")
    @Mapping(target = "replicas", expression = "java(configuration.replicas())")
    @Mapping(target = "metadata", expression = "java(configuration.metadata())")
    @Mapping(target = "republish", expression = "java(configuration.republish().map(republishMapper::map).orElse(null))")
    @Mapping(target = "mirror", expression = "java(configuration.mirror().map(mirrorMapper::map).orElse(null))")
    @Mapping(target = "sources", expression = "java(configuration.sources().stream().map(sourceMapper::map).toList())")
    @Mapping(target = "limitMarker", expression = "java(configuration.limitMarkerTtl().orElse(null))")
    @Mapping(target = "compression", expression = "java(configuration.compression())")
    @Mapping(target = "placement", expression = "java(configuration.placement().map(Mappers.getMapper(PlacementMapper.class)::map).orElse(null))")
    io.nats.client.api.KeyValueConfiguration map(KeyValueConfiguration configuration);

    default java.util.Optional<Placement> placement(io.nats.client.api.Placement placement) {
        return java.util.Optional.ofNullable(placement).map(Mappers.getMapper(PlacementMapper.class)::map);
    }

    default io.nats.client.api.StorageType map(StorageType storageType) {
        final var mapper = Mappers.getMapper(StorageTypeMapper.class);
        return mapper.map(storageType);
    }
}
