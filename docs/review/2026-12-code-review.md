# Code review: December 2026

Review of `release/4.0.x` at 4.0.2 (`e24691ec`). Every finding below was agreed in a review session; terms follow [GLOSSARY.md](../../GLOSSARY.md), and [ADR 0001](../adr/0001-build-time-discovery-of-channels-and-datasources.md) records the build-time discovery decision.

Paths are abbreviated:

- `CR/` = `client/runtime/src/main/java/io/quarkiverse/reactive/messaging/nats/jetstream/client/`
- `MR/` = `messaging/runtime/src/main/java/io/quarkiverse/reactive/messaging/nats/jetstream/connector/`

**Branch policy**: non-breaking fixes go to `release/4.0.x` (4.0.3); defaults changes, renames and API removals go to `main`.

---

## Part 1: `release/4.0.x`

### 1.0 Prerequisite refactorings (internal, do first)

- [ ] **Collapse the eight `ConsumerImpl` pipelines** (`next`/`fetch`/`subscribe` × with/without class) into one builder parameterised by a deserializer, so the fixes below are made once. `CR/ConsumerImpl.java:45-180`
- [ ] **Merge `store/configuration` into `stream/configuration`**: delete the duplicated Mirror, Source, Placement, Republish, External, ConsumerSource, SubjectTransform and Optional mappers. `CR/store/configuration/*Mapper.java`
- [ ] **One outgoing channel configuration path**: request/reply uses the generated `JetStreamConnectorOutgoingConfiguration`; delete the hand-written parser and the duplicated reply defaults. `MR/configuration/PublisherChannelConfigurationFactoryImpl.java:39-60`, `MR/reply/RequestReply.java:32,38`

### 1.1 Consuming messages

- [ ] **Pull subscribe loop spins at 100% CPU on a closed connection**: `fetch` turns `IllegalStateException` into an empty batch, and `repeating().whilst(v -> true)` repeats it immediately. End the loop with a failure instead. `CR/ConsumerImpl.java:109-112,235-236`
- [ ] **Subscribe executor is created at assembly time**: a retry or second subscription hits `RejectedExecutionException`; an unsubscribed Multi leaks the executor. Create it inside a `deferred`. `CR/ConsumerImpl.java:106,126,145,166`
- [ ] **Pull subscriptions are never unsubscribed**: every `fetch()`, subscribe and retry leaks a `JetStreamSubscription`; messages delivered to an orphaned pull request wait out ack-wait. `CR/ConsumerImpl.java:189-194`
- [ ] **Deserialization failure kills the stream**: the message is never nak'd, the rest of its batch is dropped, and the process span is never ended. Handle it per message through the channel's failure strategy, defaulting to `term()` (see 1.5). `CR/ConsumerImpl.java:53,65,79,95,116,136,154,175`
- [ ] **Null payload round trip fails**: written as `byte[0]` (`CR/message/JacksonSerializer.java:24`), and an empty array is then passed to Jackson (`CR/ConsumerImpl.java:298`). Read an empty payload back as null.
- [ ] **Payload class chosen by a message header**: `message.type` makes Jackson instantiate any class the thread context class loader can see, and an unknown class falls back to an unchecked `byte[]` cast. Prefer the configured payload type; otherwise accept only allow-listed classes or classes under the application's packages; fail the message instead of casting. `CR/message/Headers.java:27-29,186-193`, `CR/ConsumerImpl.java:285-290`
- [ ] **`next()` swallows failures**: `IllegalStateException | InterruptedException` become "no message" and the interrupt flag is lost. `CR/ConsumerImpl.java:211-212`
- [ ] **Server round trip after taking a message**: `getConsumerInfo()` per message in `next` and per batch in `fetch`; a failure loses an already delivered message until ack-wait. Use `getCachedConsumerInfo()`. `CR/ConsumerImpl.java:205,226`
- [ ] **`fetch` ignores cancellation**: it keeps pulling and drops the rest of the batch without a nak. Check `emitter.isCancelled()`. `CR/ConsumerImpl.java:228-233`
- [ ] **Push subscribe NPE on a missing consumer**: report "consumer not found" instead. `CR/ConsumerImpl.java:150`, `CR/ConsumerManagementImpl.java:84`
- [ ] **Blocking calls on the event loop** after `emitOn(runOnContext)`: `StreamManagementImpl.addSubject`/`removeSubject` → `updateStream`, and push subscribe bind. Add `runSubscriptionOn(threadPool())`. `CR/StreamManagementImpl.java:66-77,171-177`, `CR/ConsumerImpl.java:147-150`

### 1.2 Acknowledgement and publishing

- [ ] **`ack()` completes before the server confirms**, contrary to its Javadoc. Make it wait for confirmation by default (`ackSync` on the client pool) and add a channel `ack-mode` = `sync` | `async`. `CR/message/MessageImpl.java:26`, `CR/message/Message.java:124-126`
- [ ] **`PublishHeaders` changed in place**: republishing a message reuses its generated `Nats-Msg-Id`, and the server drops it as a duplicate; stale payload-type headers survive. Copy the headers on publish. `CR/PublisherImpl.java:88-100`, `CR/message/tracing/HeadersTextMapSetter.java:18`

### 1.3 Streams and stores

- [ ] **`addSubject` never detects an existing subject**: it checks `streamState().subjects()`, which is empty unless filtered. Check `configuration().subjects()`. `CR/StreamManagementImpl.java:156`
- [ ] **KV `put`/`create` can return null**: re-reading by revision races with concurrent writes. Build the entry from the write result. `CR/KeyValueImpl.java:56,66,77`
- [ ] **`addIfAbsent` lists all names, then creates**: look the resource up by name and catch "not found" instead; stop double-wrapping management exceptions. `CR/ConsumerManagementImpl.java:26-30,93-98`, `CR/StreamManagementImpl.java:83-94`, `CR/KeyValueManagementImpl.java:22-33`, `CR/ObjectStoreManagementImpl.java`
- [ ] **Configuration drift is silent**: when an existing resource differs from its config, log a warning (reconcile on main, see 2.3).

### 1.4 Connection and lifecycle

- [ ] **Close order loses in-flight work**: call `connection.drain(timeout)`, then close the connection, then the connection executor, then the pool. Add `connection.drain-timeout`. `CR/ClientImpl.java:157-170`
- [ ] **`ConnectionExecutor.close()`** calls `shutdown()` and `shutdownNow()` back to back without waiting. `CR/connection/ConnectionExecutor.java:44-48`. **`ClientBeanDestroyer`** logs without the stack trace and does not restore the interrupt flag. `CR/ClientBeanDestroyer.java:20`
- [ ] **Clients are created lazily**: a datasource with no configured resources connects on first use, possibly on an event loop, and captures that request's Vert.x context. Create every `Client` at startup. `CR/JetStreamResourceInitializer.java:51-58`, `CR/VertxClientFactory.java:25`
- [ ] **`NativeConnectionDelegate` bugs**: drops the `JetStreamOptions` and `KeyValueOptions` it is given, and `outgoingPendingBytes()` returns the message count. `CR/connection/NativeConnectionDelegate.java:258-261,278-281,309-312`
- [ ] **Connection events logged twice**: the 4-argument listener method calls the 2-argument one. `CR/connection/ConnectionListenerImpl.java:43`
- [ ] **Errors logged at debug level**: `exceptionOccurred` and `pullStatusError` should log at warn. `CR/connection/ErrorListenerImpl.java:18-20`
- [ ] **`connection.error-listener` cannot work**: `Optional<ErrorListener>` with no converter. Support an `ErrorListener` bean marked `@Identifier("<datasource>")`, deprecate the setting, and log a warning when it is set. `CR/configuration/ConnectionConfiguration.java:54-55`

### 1.5 Connector

- [ ] **Incoming retry backoff never resets**: Mutiny's `withBackOff` keeps its attempt count for the life of the pipeline (about 2.8 h after 10 failures). Reset it once a subscription is healthy, and add `retry-max-backoff` (default about 5 min). `MR/processors/MessagePublisherProcessor.java:69`
- [ ] **Outgoing health ignores publish failures**: `Client.publish` turns a failure into a nack followed by success, so the failure branch never runs and readiness stays UP. `MR/processors/MessageSubscriberProcessor.java:53-71`, `CR/PublisherImpl.java:49`
- [ ] **Outgoing order not kept**: `transformToUniAndMerge` allows up to 256 publishes in flight. Concatenate by default; add an opt-in `max-inflight`. `MR/processors/MessageSubscriberProcessor.java:53`
- [ ] **Messages dropped after `stop()`** are neither acked nor nacked, so senders hang. Nack them. `MR/processors/MessageSubscriberProcessor.java:52`
- [ ] **Failure strategy**: add `term()` and `inProgress()` to the client `Message`, and a channel `failure-strategy` = `nak` (default) | `term` | `fail`.
- [ ] **Check incoming channel config at startup**: a missing `consumer`, or a configured push consumer bound to an incoming channel, fails startup. A consumer missing on the server keeps today's retries. `MR/configuration/ConsumerChannelConfiguration.java:62-65`
- [ ] **Reply-subject header hijacks unrelated outgoing channels**: propagated incoming `MessageHeaders` override the channel subject and skip `Subjects.matches`. `MR/message/Messages.java:47-57`, `CR/PublisherImpl.java:117-120`

### 1.6 Request/reply

- [ ] **Pending reply registered eagerly**: it leaks when nobody subscribes and breaks `retry()`. Register it inside `Uni.createFrom().deferred`. `MR/reply/RequestReplyImpl.java:72-90`
- [ ] **Blocking await inside `updateAndGet`**: it fails on an event loop and creates duplicates under contention. `MR/reply/RequestReplyImpl.java:167-172,185-190`
- [ ] **`reset()` never deletes the reply consumer** (an unsubscribed Uni) and never fails pending replies; the same applies to `onSubscriptionFailure`. `MR/reply/RequestReplyImpl.java:151,206-222`
- [ ] **Invalid reply consumer name** for dotted channel names; jnats rejects `.`. Sanitize the channel name. `MR/reply/RequestReplyImpl.java:194`
- [ ] **Reply consumer can die silently** after a long disconnect: add an idle heartbeat and run `reset()` when it is missed (behaviour against a real server is not yet verified). `MR/reply/ConsumerConfiguration.java`
- [ ] **`getPendingReplies()`** returns the live map although it is documented as unmodifiable. `MR/reply/RequestReplyImpl.java:65-67`

### 1.7 Configuration

- [ ] **Mirror and source mappers produce empty objects** (`Mirror.builder().build()`), so mirrors and sources are silently dropped, and `addSubject` on a sourced stream is rejected. `CR/stream/configuration/MirrorMapper.java:12`, `SourceMapper.java:12`. Add tests.
- [ ] **KV `maximum-value-size` and `sources` ignored** (`ignore = true`). `CR/store/configuration/KeyValueConfigurationMapper.java:19-20,27`
- [ ] **Consumer `headers-only` not mapped** to jnats. `CR/consumer/configuration/ConsumerConfigurationMapper.java:39-93`
- [ ] **`no-ack`**: change its default to `false` and map it (behaviour unchanged). `CR/stream/configuration/StreamConfiguration.java:161-162`, `StreamConfigurationMapper.java:42,91`
- [ ] **`sealed`**: deprecate it and log a warning when set. `CR/stream/configuration/StreamConfiguration.java:244-245`
- [ ] **`duplicate-window=0`** is documented as "disabled" but gives the server default of 2 minutes. Fix the docs and Javadoc. `CR/stream/configuration/StreamConfiguration.java:173-179`
- [ ] **Required primitives in optional groups**: give `Mirror`/`Source.startSequence`, `ConsumerLimits.maxAckPending` and `Republish.headersOnly` defaults.
- [ ] **Named-only datasources**: create the default `Client` only when its connection is configured or Dev Services is active; drop the docs' false default of `nats://localhost:4222`. `CR/configuration/ConnectionConfiguration.java:17-18`
- [ ] **Default `name` and `bucket-name` to the map key.**
- [ ] **Startup warning** when a non-durable consumer is created from config.
- [ ] **Build-time discovery** (ADR 0001): replace the false fallback Javadoc in `messaging/deployment/.../JetStreamProcessor.java:130-132`, and fail with a message that names the missing channel or datasource.

### 1.8 Documentation

- [ ] Connection keys that don't exist (`connection-timeout`, `connection-attempts`, `connection-backoff`) appear in both `index.adoc` tables; use `timeout` and `maximum-reconnects`. Better still, replace the hand-copied tables with the generated config reference.
- [ ] Dev Services image default: the docs say `nats:2.11`, the code has `nats:2.15`.
- [ ] Stale Javadoc: `ClientBeanCreator`/`ClientBeanDestroyer` reference `JetStreamProcessor`; `ThreadPoolConfiguration` says the pool is "for publishing"; `DataSourceConfiguration.connection()` says it returns an `Optional`; `maximumReconnects`; `maxMessagesPerSubject`.
- [ ] CLAUDE.md: the configuration hierarchy still describes `pull-consumers`/`push-consumers`, and the message flow says incoming channels use "pull or push" consumers.

---

## Part 2: `main` (breaking)

### 2.1 Defaults aligned with NATS

- [ ] Consumers created from config: `durable=true`; keep the startup warning for a consumer that sets `durable=false` explicitly.
- [ ] Streams: `retention-policy=Limits`.
- [ ] KV stores: `max-history-per-key=1`.
- [ ] Migration notes for all three.

### 2.2 Public API

- [ ] Delete the hand-written `Native*` delegates (about 1,300 lines); `nativeConnection()` returns the jnats `Connection`, documented as an escape hatch whose lifecycle the extension owns.
- [ ] Move jnats-typed factories (`Message.of(NativeMessage, …)`, `MessageMetadata.of(NatsJetStreamMetaData)`, `AcknowledgeMetadata.of(PublishAck)`, `Headers.to()`) into internal packages.
- [ ] Fold `client.consumer.Consumer` (`next`/`fetch`/`subscribe`) into `Client`; **Consumer** then means only the server resource.
- [ ] Remove `connection.error-listener` and `sealed`.
- [ ] Remove the redundant `Mirror`/`Source` `name` vs `source-name` pair.
- [ ] Use `Duration` for channel `timeout`, `retry-backoff` and `reply.*`.
- [ ] `Client.publish` fails its Uni after nacking a failed publish instead of succeeding, and does not nack a message whose `ack()` threw. `CR/PublisherImpl.java:45-49`
- [ ] A `String` payload is written and read as raw UTF-8 instead of a quoted JSON string (wire format change).
- [ ] Make `RequestReplyImpl`, `RequestReplyFactory` and `Messages` non-public; stop exposing `PendingReply`'s `CompletableFuture`; rename `reply.TimeoutException`; return a failed Uni instead of throwing from `request()`.

### 2.3 Behaviour

- [ ] `addIfAbsent` reconciles existing resources behind a per-datasource `quarkus.messaging.nats[.<datasource>].reconcile` flag (default `false`, which keeps the drift warning): update fields that can change, and fail startup on an immutable one, naming the resource and the field.
- [ ] Stop routing every result through one per-Client Vert.x context: deliver on the caller's context when there is one, otherwise don't hop.

### 2.4 Connector structure

- [ ] Rename to `IncomingChannelProcessor`/`OutgoingChannelProcessor` and `IncomingChannelConfiguration`/`OutgoingChannelConfiguration`.
- [ ] Pull health, stop and readiness into one abstract base; one factory and one bean creator.
- [ ] Add `stop()` to `MessageProcessor`, so `MessageProcessorBeanDestroyer` no longer needs `instanceof`.
- [ ] A processor that fails to build is DOWN for its channel instead of failing the whole endpoint. (Health not creating processor beans moved to 3.1.)

---

## Part 3: Follow-up review, 21 December 2026

A second review of `main` (4.0.2), checked against `review-fixes`. Findings already fixed there are not repeated. Part 2 above was updated with this session's breaking decisions: `Client.publish` failing, raw `String` payloads, the scope of the `reconcile` flag, and keeping the warning for explicit `durable=false`.

### 3.1 `release/4.0.x`: bugs

- [ ] **Lost nak on a cancelled pull**: `fetch` naks a message taken after cancellation with `nak()`, but the release finalizer may already have unsubscribed, so the nak fails and the message waits out ack-wait. Use `nakUnbound`. `CR/ConsumerImpl.java:424-428`
- [ ] **Consumer worker threads keep the JVM alive**: `ConsumerWorkerThread` is non-daemon and only `onTermination` shuts its executor down. Make it daemon and let `Client.close()` shut down the executors it still tracks. `CR/consumer/ConsumerWorkerThread.java:9`, `CR/ConsumerImpl.java:183-196`
- [ ] **Outgoing verification backoff has no cap**: `MessageSubscriberProcessor.verify()` uses `withBackOff(initial)`. Cap it with `retry-max-backoff` as on incoming channels. `MR/processors/MessageSubscriberProcessor.java:167`
- [ ] **`removeSubject` always updates the stream**, even when the subject is absent. `CR/StreamManagementImpl.java:211`
- [ ] **Resource initialization order**: consumers are created before **Key-value stores** and **Object stores**, so a consumer on a `KV_`/`OBJ_` backing stream fails. Create the stores first. `CR/JetStreamResourceInitializer.java:65-66`
- [ ] **Health creates processors that never started**: `JetStreamConnector` iterates every processor bean, so disabled or unwired channels report DOWN. Report only the processors handed out by `getPublisher()`/`getSubscriber()`. `MR/JetStreamConnector.java:117-122`
- [ ] **Typed `byte[]` receive is broken**: `toBytes` writes raw bytes, but `readValue(bytes, byte[].class)` expects base64 JSON. Pass `byte[]` through raw on both sides. `CR/message/JacksonSerializer.java:14`
- [ ] **Dev Services detection**: misses `connection.servers[0]=` and the `default.` alias, and injects `nats://` when TLS is configured. (Dev Services for named **Datasources** is out of scope.) `client/deployment/.../JetStreamDevServicesProcessor.java:73,93,113`
- [ ] **Request/reply nits**: the emitter buffer is hard-coded to 1024 instead of `defaultBufferSize`; `containsKey` + `get` is a double lookup; `UuidCorrelationIdHandler` checks a regex and `UUID.fromString`. `MR/reply/RequestReplyImpl.java:62,149,157`, `MR/reply/UuidCorrelationIdHandler.java:34`
- [ ] **Docs**: a message that is never acked keeps its process span open, and push delivery buffers while the downstream is slow; both are bounded by `max-ack-pending`. Document it instead of adding an overflow strategy.

### 3.2 `release/4.0.x`: optimizations

- [ ] `next()` calls `getConsumerContext` (a server round trip) on every call; cache the context per stream and consumer, and cache `connection.jetStream()`. `CR/ConsumerImpl.java:285-290,625-628`
- [ ] Every **Key-value store** and **Object store** operation rebuilds its jnats handle, which costs an extra STREAM.INFO. Memoize it. `CR/KeyValueImpl.java:208`, `CR/ObjectStoreImpl.java:176`
- [ ] `consumers()` makes N+1 calls; use one `getConsumers`. `CR/ConsumerManagementImpl.java:93`
- [ ] `Mappers.getMapper` is called per invocation at 41 call sites; hold mappers in `static final` fields.
- [ ] Consumer metadata is set twice. `CR/consumer/configuration/ConsumerConfigurationMapper.java:67,91`
- [ ] A new `Health` is allocated for every successful publish; set it only when the state changes. `MR/processors/MessageSubscriberProcessor.java:84`

