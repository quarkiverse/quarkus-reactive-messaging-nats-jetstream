package io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment;

import static io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment.NatsClientProcessor.FEATURE;
import static io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment.container.JetStreamContainer.DEV_SERVICE_LABEL;
import static io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment.container.JetStreamContainer.NATS_PORT;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jboss.logging.Logger;
import org.testcontainers.utility.DockerImageName;

import io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment.container.JetStreamContainer;
import io.quarkiverse.reactive.messaging.nats.jetstream.client.deployment.container.JetStreamContainerConfiguration;
import io.quarkus.deployment.IsDevServicesSupportedByLaunchMode;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.annotations.BuildSteps;
import io.quarkus.deployment.builditem.*;
import io.quarkus.deployment.dev.devservices.DevServicesConfig;
import io.quarkus.devservices.common.ComposeLocator;
import io.quarkus.devservices.common.ContainerLocator;
import io.quarkus.runtime.LaunchMode;
import io.quarkus.runtime.configuration.ConfigUtils;

/**
 * Starts a NATS JetStream broker as dev service if needed.
 * It uses <a href="https://hub.docker.com/nats">NATS</a> as image.
 */
@BuildSteps(onlyIf = { IsDevServicesSupportedByLaunchMode.class, DevServicesConfig.Enabled.class })
public class JetStreamDevServicesProcessor {
    private static final Logger log = Logger.getLogger(JetStreamDevServicesProcessor.class);

    private static final ContainerLocator jetStreamContainerLocator = new ContainerLocator(DEV_SERVICE_LABEL, NATS_PORT);

    @SuppressWarnings("resource")
    @BuildStep
    public void startJetstreamContainer(LaunchModeBuildItem launchMode,
            DockerStatusBuildItem dockerStatusBuildItem,
            DevServicesComposeProjectBuildItem composeProjectBuildItem,
            List<DevServicesSharedNetworkBuildItem> devServicesSharedNetworkBuildItem,
            ClientBuildTimeConfiguration configuration,
            BuildProducer<DevServicesResultBuildItem> devServicesResult,
            DevServicesConfig devServicesConfig) {

        JetStreamDevServicesBuildTimeConfiguration devServicesBuildTimeConfiguration = configuration.devservices();

        boolean useSharedNetwork = DevServicesSharedNetworkBuildItem.isSharedNetworkRequired(devServicesConfig,
                devServicesSharedNetworkBuildItem);

        if (!natsDevServicesEnabled(dockerStatusBuildItem, devServicesBuildTimeConfiguration)) {
            // If the dev services are disabled, we don't need to do anything
            return;
        }

        discoverRunningService(composeProjectBuildItem, launchMode.getLaunchMode(),
                devServicesBuildTimeConfiguration, useSharedNetwork)
                .ifPresentOrElse(devServicesResult::produce, () -> devServicesResult
                        .produce(DevServicesResultBuildItem.owned().feature(FEATURE)
                                .serviceName(devServicesBuildTimeConfiguration.serviceName())
                                .serviceConfig(devServicesBuildTimeConfiguration)
                                .startable(
                                        () -> new JetStreamContainer(
                                                DockerImageName.parse(devServicesBuildTimeConfiguration.imageName()),
                                                devServicesBuildTimeConfiguration.port().orElse(null),
                                                composeProjectBuildItem.getDefaultNetworkId(), useSharedNetwork,
                                                containerConfiguration(devServicesBuildTimeConfiguration))
                                                // Dev Service discovery works using a global dev service label applied in DevServicesCustomizerBuildItem
                                                // for backwards compatibility we still add the custom label
                                                .withSharedServiceLabel(launchMode.getLaunchMode(),
                                                        devServicesBuildTimeConfiguration.serviceName()))
                                .configProvider(Map.of(
                                        "quarkus.messaging.nats.connection.servers",
                                        container -> "nats://" + container.getConnectionInfo(),
                                        "quarkus.messaging.nats.connection.username",
                                        container -> devServicesBuildTimeConfiguration.username(),
                                        "quarkus.messaging.nats.connection.password",
                                        container -> devServicesBuildTimeConfiguration.password()))
                                .build()));
    }

    private Optional<DevServicesResultBuildItem> discoverRunningService(
            DevServicesComposeProjectBuildItem composeProjectBuildItem,
            LaunchMode launchMode,
            JetStreamDevServicesBuildTimeConfiguration devServicesBuildTimeConfiguration,
            boolean useSharedNetwork) {
        return jetStreamContainerLocator
                .locateContainer(devServicesBuildTimeConfiguration.serviceName(), devServicesBuildTimeConfiguration.shared(),
                        launchMode)
                .or(() -> ComposeLocator.locateContainer(composeProjectBuildItem,
                        List.of(devServicesBuildTimeConfiguration.imageName()),
                        NATS_PORT, launchMode, useSharedNetwork))
                .map(containerAddress -> {
                    String serverUrl = "nats://" + containerAddress.getUrl();
                    return DevServicesResultBuildItem.discovered()
                            .feature(FEATURE)
                            .containerId(containerAddress.getId())
                            .config(Map.of(
                                    "quarkus.messaging.nats.connection.servers", serverUrl,
                                    "quarkus.messaging.nats.connection.username", devServicesBuildTimeConfiguration.username(),
                                    "quarkus.messaging.nats.connection.password", devServicesBuildTimeConfiguration.password()))
                            .build();
                });
    }

    private boolean natsDevServicesEnabled(DockerStatusBuildItem dockerStatusBuildItem,
            JetStreamDevServicesBuildTimeConfiguration devServicesConfig) {
        if (!devServicesConfig.enabled()) {
            // explicitly disabled
            log.debug("Not starting devservices for NATS as it has been disabled in the config");
            return false;
        }

        boolean needToStart = !ConfigUtils.isPropertyNonEmpty("quarkus.messaging.nats.connection.servers");
        if (!needToStart) {
            log.debug("Not starting dev services for NATS as servers have been provided");
            return false;
        }

        if (!dockerStatusBuildItem.isContainerRuntimeAvailable()) {
            log.warn("Please configure quarkus.messaging.nats.connection.servers for NATS or get a working docker instance");
            return false;
        }

        return true;
    }

    private JetStreamContainerConfiguration containerConfiguration(JetStreamDevServicesBuildTimeConfiguration configuration) {
        return JetStreamContainerConfiguration.of(
                configuration.username(),
                configuration.password(),
                configuration.tlsConfiguration().isPresent(),
                configuration.tlsConfiguration()
                        .map(JetStreamDevServicesBuildTimeConfiguration.TlsConfiguration::certificateFile).orElse(null),
                configuration.tlsConfiguration().map(JetStreamDevServicesBuildTimeConfiguration.TlsConfiguration::keyFile)
                        .orElse(null));
    }
}
