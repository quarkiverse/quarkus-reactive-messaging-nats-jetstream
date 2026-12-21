# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

This is a Quarkus extension that integrates NATS JetStream with SmallRye Reactive Messaging, allowing Quarkus applications to use NATS JetStream for message streaming in both JVM and Native modes. The connector name is `quarkus-jetstream`.

## Build Commands

### Full Build
```bash
./mvnw clean install
```

### Build without formatting
```bash
./mvnw clean install -Dno-format
```

### Native Build
```bash
./mvnw install -Dnative -Dquarkus.native.container-build -Dnative.surefire.skip
```

### Run Tests Only
```bash
./mvnw test
```

### Run Integration Tests
```bash
./mvnw verify -Pit
```

### Run Single Test
```bash
# For client extension tests
./mvnw test -pl client/runtime -Dtest=ClassName
./mvnw test -pl client/deployment -Dtest=ClassName

# For messaging extension tests
./mvnw test -pl messaging/deployment -Dtest=ClassName

# For integration tests
./mvnw test -pl client/integration-tests -Dtest=ClassName
./mvnw test -pl messaging/integration-tests -Dtest=ClassName
```

### Build Documentation
```bash
./mvnw install -Pdocs
```

## Module Structure

This is a multi-module Maven project containing two Quarkus extensions:

- **client/**: The NATS client extension (`quarkus-nats-jetstream-client`)
  - **client/runtime/**: Reactive NATS/JetStream client, datasource configuration (`quarkus.messaging.nats.*`), `Client` CDI beans, TLS, tracing and resource (stream/consumer/KV/object store) initialization
  - **client/deployment/**: Build steps registering the `Client` beans, serializer, tracing, native image support and Dev Services
  - **client/integration-tests/**: End-to-end tests of the client extension on its own (JVM and Native)
- **messaging/**: The SmallRye Reactive Messaging connector extension (`quarkus-messaging-nats-jetstream`), built on the client extension
  - **messaging/runtime/**: The `quarkus-jetstream` connector, message processors, channel configuration and request/reply
  - **messaging/deployment/**: Build steps registering the connector and per-channel processor beans
  - **messaging/integration-tests/**: End-to-end tests using the extension
- **docs/**: Documentation in AsciiDoc format

## Architecture

### Core Components

**JetStreamConnector** (`messaging/runtime/src/main/java/.../JetStreamConnector.java`):
- Main entry point implementing both `InboundConnector` and `OutboundConnector`
- Creates publishers for incoming channels and subscribers for outgoing channels
- Manages health reporting for all message processors
- Uses factory pattern to create processor instances

**Message Processors**:
- **MessagePublisherProcessor**: Handles incoming messages from NATS JetStream; **Incoming channels** always bind to their consumer as pull
- **MessageSubscriberProcessor**: Handles outgoing messages to NATS JetStream
- Located in `messaging/runtime/src/main/java/.../processors/`
- Each processor tracks its own health status

**Client Layer** (`client/runtime/src/main/java/.../client/`):
- **connection/**: Manages NATS connections and configuration
- **context/**: Handles JetStream context creation and management
- **consumer/**: Consumer implementations (pull and push)
- **publisher/**: Message publishing logic
- **stream/**: Stream management and configuration
- **store/**: Key/Value store support
- **tracing/**: OpenTelemetry integration for distributed tracing

**Configuration** (`client/runtime/src/main/java/.../client/configuration/` for datasources, `messaging/runtime/src/main/java/.../connector/configuration/` for channels):
- `*Mapper` classes (MapStruct) map between Quarkus configuration and NATS JetStream API objects
- Handles stream, consumer (pull and push options), key-value store and object store configuration

### Message Flow

**Incoming (Pull Consumer → Application)**:
1. `JetStreamConnector.getPublisher()` called by SmallRye Reactive Messaging
2. Factory creates appropriate `MessagePublisherProcessor`
3. Processor binds to the configured NATS JetStream consumer as a pull consumer and fetches messages
4. Messages flow to application via Reactive Streams `Publisher`

**Outgoing (Application → JetStream Stream)**:
1. `JetStreamConnector.getSubscriber()` called by SmallRye Reactive Messaging
2. Factory creates `MessageSubscriberProcessor`
3. Application publishes messages via Reactive Streams `Subscriber`
4. Processor publishes to specified NATS JetStream subject/stream

### Configuration Hierarchy

1. **Connection-level**: `quarkus.messaging.nats.connection.*` - Defines NATS server connection
2. **Stream-level**: `quarkus.messaging.nats.streams.[stream-name].*` - Defines JetStream streams
3. **Consumer-level**: `quarkus.messaging.nats.consumers.[consumer-name].*` - A flat map; each consumer names its `stream`. `pull-options.*` and `push-options.*` are nested groups, but an **Incoming channel** always binds to its consumer as pull (`push-options` only apply to consumers used through the `Client` API, such as the request/reply consumer)
4. **Channel-level**: `mp.messaging.incoming.[channel].*` or `mp.messaging.outgoing.[channel].*` - Maps channels to streams/consumers/subjects

Named datasources repeat levels 1-3 under `quarkus.messaging.nats.data-sources.[datasource-name].*`; a channel selects one with its `datasource` attribute.

## Key Development Notes

### Testing Strategy

- **client/runtime/src/test/**: Unit tests of the client (tracing, configuration mapping)
- **client/deployment/src/test/**: Tests that start a Quarkus application with only the client extension (no Reactive Messaging) and use the `Client` against Dev Services (prior art: `ClientExtensionTest`; `LogCapture` captures logs while the app runs). The NATS container used by Dev Services and these tests is `JetStreamContainer` in `client/deployment`
- **messaging/deployment/src/test/**: Unit tests that start a Quarkus application with the extension
- **client/integration-tests/src/test/**: Integration tests of the client extension without Reactive Messaging (JVM and Native)
- **messaging/integration-tests/src/test/**: Integration tests using the full extension (JVM and Native)
- Tests use Quarkus Dev Services to automatically start a NATS container via Testcontainers
- Common test utilities in `messaging/deployment/src/test/java/.../test/`

### Dev Services

The extension provides Dev Services support that automatically starts a NATS server container during development and testing. Configuration in `client/deployment/src/main/java/.../client/deployment/JetStreamDevServicesProcessor.java`.

### Client Thread Pool

Each `Client` owns a thread pool (`ClientThreadPool`), configured per datasource with `quarkus.messaging.nats.thread-pool.*` (`ThreadPoolConfiguration`) and shut down in `Client.close()`. All blocking client calls (publish, `next`/`fetch`, sync acks, push subscription binding, stream/consumer/KV/object store operations) run on it via `Context.threadPool()`. It is a jboss-threads `EnhancedQueueExecutor`, or a virtual thread per task when `thread-pool.virtual-threads=true`. The `subscribe(...)` pull loops use dedicated single-thread executors with daemon threads (`ConsumerWorkerThread`), which `ClientImpl.close()` shuts down after closing the connection if a subscription was never cancelled.

The NATS connection never uses that pool or Quarkus's global `ExecutorService` bean: `AbstractClientFactory` gives `Options.executor` a dedicated `ConnectionExecutor` (thread-per-task with daemon threads, `client/runtime/.../client/connection/ConnectionExecutor.java`). This keeps jnats's permanently running socket reader and writer loops off the global pool, which Quarkus shuts down early in the shutdown sequence and which would otherwise not terminate before the client is closed, and off JVM exit.

`ClientImpl.close()` is bounded by `connection.drain-timeout`: it waits at most half of it for in-flight client pool work (the pool keeps accepting work, so sync acks still run), drains the connection with the rest, closes the connection, then closes the connection executor (waiting before interrupting) and finally the pool.

Every `Client` is created and connected at startup by `JetStreamResourceInitializer`, on its own new Vert.x event loop context (never the caller's). Connection errors go to the `io.nats.client.ErrorListener` bean qualified with `@Identifier("<datasource>")`, or else to `ErrorListenerImpl`, which logs at warn. Missed idle heartbeats fail only push subscriptions made with `subscribeFailingOnMissedHeartbeats` (the request/reply reply consumer, `reply.idle-heartbeat`), through `HeartbeatAlarms`.

### GraalVM Native Support

Native image configuration for the NATS Java client (reflection, runtime-initialized classes, SSL) is handled by `NatsClientProcessor` in `client/deployment/`.

### Annotation Processors

The build uses several annotation processors:
- SmallRye Connector Attribute Processor: Generates connector configuration metadata
- Lombok: For code generation
- Quarkus Extension Processor: Generates extension metadata

### Channel Configuration Requirements

**Incoming channels** require:
- `stream`: The JetStream stream name
- `consumer`: The consumer name, configured under `quarkus.messaging.nats.consumers` or already present on the server; the channel binds to it as a pull consumer

**Outgoing channels** require:
- `stream`: The JetStream stream name
- `subject`: The subject to publish to

Optional channel settings with behavioural impact: incoming `ack-mode` (sync default, async), `failure-strategy` (nak default, term, fail; also applied to messages whose payload type cannot be resolved, while undeserializable payloads are always terminated), `retry-backoff`/`retry-max-backoff`; outgoing `max-inflight` (default 1: publishes in send order), `reply.route` (default true), and for request/reply `reply.idle-heartbeat`. Client-level: `connection.drain-timeout`, build-time `quarkus.messaging.nats.allowed-payload-types` (type-header allow-list).

### Health Checks

The connector implements `HealthReporter` and reports both liveness and readiness based on the health status of all active message processors (connection state, consumer state, etc.).

## Technology Stack

- **Quarkus**: 4.0.0.Beta1
- **Java**: 21 (minimum, `maven.compiler.release`)
- **NATS Java Client**: 2.27.0
- **SmallRye Reactive Messaging**: Provided by Quarkus BOM
- **OpenTelemetry**: For distributed tracing
- **Lombok**: For reducing boilerplate
- **Jackson**: For JSON serialization/deserialization

## Agent skills

### Issue tracker

Issues and specs are tracked in GitHub Issues on quarkiverse/quarkus-reactive-messaging-nats-jetstream, using the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default triage labels: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.
