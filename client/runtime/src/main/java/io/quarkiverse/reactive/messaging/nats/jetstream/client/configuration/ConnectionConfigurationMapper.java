package io.quarkiverse.reactive.messaging.nats.jetstream.client.configuration;

import java.util.Optional;

import javax.net.ssl.SSLContext;

import jakarta.enterprise.inject.spi.CDI;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "cdi")
public interface ConnectionConfigurationMapper {

    @Mapping(target = "servers", expression = "java(configuration.servers())")
    @Mapping(target = "username", expression = "java(configuration.username())")
    @Mapping(target = "password", expression = "java(configuration.password())")
    @Mapping(target = "token", expression = "java(configuration.token())")
    @Mapping(target = "timeout", expression = "java(configuration.timeout())")
    @Mapping(target = "maximumReconnects", expression = "java(configuration.maximumReconnects())")
    @Mapping(target = "errorListener", expression = "java(java.util.Optional.empty())")
    @Mapping(target = "drainTimeout", expression = "java(configuration.drainTimeout())")
    @Mapping(target = "bufferSize", expression = "java(configuration.bufferSize())")
    @Mapping(target = "tlsAlgorithm", expression = "java(configuration.tlsAlgorithm())")
    @Mapping(target = "credentialPath", expression = "java(configuration.credentialPath())")
    @Mapping(target = "sslContext", expression = "java(sslContext(configuration))")
    @Mapping(target = "tlsVerifyHostname", expression = "java(tlsVerifyHostname(configuration))")
    @Mapping(target = "inboxPrefix", expression = "java(configuration.inboxPrefix())")
    ConnectionConfigurationRecord map(ConnectionConfiguration configuration);

    default Optional<SSLContext> sslContext(final ConnectionConfiguration configuration) {
        final var factory = CDI.current().select(TlsContextFactory.class).get();
        return configuration.tlsConfigurationName()
                .map(factory::create)
                .map(TlsContext::sslContext);
    }

    default boolean tlsVerifyHostname(final ConnectionConfiguration configuration) {
        final var factory = CDI.current().select(TlsContextFactory.class).get();
        return configuration.tlsConfigurationName()
                .map(factory::create)
                .map(TlsContext::verifyHostname)
                .orElse(true);
    }

}
