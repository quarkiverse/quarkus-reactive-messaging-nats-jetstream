package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import io.quarkus.arc.BeanDestroyer;
import io.quarkus.arc.SyntheticCreationalContext;
import lombok.extern.jbosslog.JBossLog;

/**
 * Closes a JetStream {@link Client} synthetic CDI bean when its {@code @ApplicationScoped} context is destroyed,
 * i.e. on application shutdown. One {@link Client} bean is registered per configured datasource by
 * {@code NatsClientProcessor} in the client deployment module and created by {@link ClientBeanCreator}.
 */
@JBossLog
public class ClientBeanDestroyer implements BeanDestroyer<Client> {

    @Override
    public void destroy(Client instance, SyntheticCreationalContext<Client> context) {
        try {
            instance.close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.errorf(e, "Interrupted while closing JetStream client");
        } catch (Exception e) {
            log.errorf(e, "Could not close JetStream client: %s", e.getMessage());
        }
    }
}
