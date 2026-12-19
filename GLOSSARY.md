# NATS JetStream for Quarkus

Two Quarkus extensions: a reactive NATS JetStream client, and a SmallRye Reactive Messaging connector (`quarkus-jetstream`) that binds application channels to JetStream streams and consumers through that client.

## Connections

**Datasource**:
A named, configured connection to a NATS server, together with the streams, consumers and stores declared under it. Every application has a default **Datasource** and may declare more by name.
_Avoid_: data source, DataSource, connection configuration

**Client**:
The runtime handle an application uses to work with exactly one **Datasource**.
_Avoid_: connection (for the handle as a whole)

## JetStream resources

**Stream**:
A JetStream stream: server-side storage of messages published to its subjects.

**Consumer**:
A JetStream consumer: a server-side view on a **Stream** that tracks which messages have been delivered and acknowledged. Never used for the application-side API that receives messages.
_Avoid_: subscription (for the server resource), receiver

**Bucket**:
The named container behind a **Key-value store** or an **Object store**; its name is the store's identity.
_Avoid_: bucket name (as a separate concept)

**Key-value store**:
A JetStream-backed **Bucket** of keys whose values are kept with a revision history.
_Avoid_: KV bucket, KeyValue (in prose)

**Object store**:
A JetStream-backed **Bucket** of named objects of arbitrary size.

## Request/reply

**Request/reply**:
An exchange on an **Outgoing channel** where the application publishes a request and awaits a single reply correlated with it.
_Avoid_: JetStreamRequestReply

**Pending reply**:
A **Request/reply** request that has been published and is still awaiting its reply or its timeout.

## Channels

**Incoming channel**:
A messaging channel that delivers messages from a **Consumer** to the application.
_Avoid_: publisher, publish processor, consumer channel

**Outgoing channel**:
A messaging channel that publishes messages from the application to a **Stream**.
_Avoid_: subscriber, subscriber processor, publisher channel
