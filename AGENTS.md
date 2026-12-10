# AGENTS.md

Spring Boot service runtime: auto-configuration for HTTP, JMS (Artemis), batch execution, caching, security, health checks, statistics and AspectJ aspects.

Part of the coldis Java libraries (`org.coldis.library`, GitHub `coldis-org/library-java-service`). Each
library is a single Maven module whose parent is `org.coldis:configuration` (sibling checkout
`../coldis-configuration`); Java version, AspectJ, Hibernate enhancement and release settings live
there.

## Packages

All under `src/main/java/org/coldis/library/`.

| Package | Holds |
|---------|-------|
| `service/batch` | `BatchService` (endpoints), `BatchServiceComponent`, `BatchExecutor` (persisted as JSONB in the key-value store) |
| `service/jms` | JMS configuration, dynamic consumer credit, stale-message filtering, listener bulkhead (bound on concurrent handlers, on by default, `org.coldis.library.service.jms.listener.bulkhead.*`; without `max-in-flight` the limit follows the cgroup CPU throttling, `...bulkhead.dynamic.*`, lowered only while JMS uses it, never above the static limit by default), thread settings, async hops limit (`maximum-async-hops`, default 50, over it to `async-hops/exceeded`; metrics `jms.async.hops`, `jms.async.hops.exceeded`), retry in reschedule (a handler failure with a retry in above `retry-in-reschedule.threshold`, default 30 s, is sent again to its queue with a scheduled delivery of at most `maximum-delay`, default 1 h, up to `maximum-reschedules`, default 30, instead of the broker redelivery; on by default), see [`doc/jms-async-hops.md`](doc/jms-async-hops.md), [`doc/jms-retry-in-reschedule.md`](doc/jms-retry-in-reschedule.md), [`doc/dynamic-consumer-credit-scaling.md`](doc/dynamic-consumer-credit-scaling.md), [`doc/stale-message-filter.md`](doc/stale-message-filter.md), [`doc/jms-listener-bulkhead.md`](doc/jms-listener-bulkhead.md) and [`doc/jms-threads.md`](doc/jms-threads.md) |
| `service/throttle` | `SynchronizedThrottle`: once-per-interval runs per key, answered from memory and shared between instances every `synchronization-interval` (`org.coldis.library.service.throttle.*`, on by default; eventually consistent, fails open, a release after the push is local only, keys stored as SHA-256 hashes, pending runs pushed on stop, so never the only control on authentication, verification or lookup-probing flows). Layered `throttle` (policy, properties, auto-configuration) → `throttle/repository` (`SynchronizedThrottleRepository`, unlogged table, a bean only with a data source and persistence enabled; without it the throttle is local only) |
| `service/statistics` | Statistics events and buffered upserts, see [`doc/statistics.md`](doc/statistics.md) |
| `service/exception` | Sets the core status codes whose business exceptions get no default retry in (`org.coldis.library.service.exception.no-retry-status-codes`: empty for none, every status keeps the default retry in; unset keeps the value in effect, the core default 400,404 in a normal startup) at startup, before any bean exists |
| `service/cpu` | Spring glue for the CPU source of per-CPU limits (core `CpuLimits`): pins `org.coldis.library.service.cpus` at startup, see [`doc/cpu-source.md`](doc/cpu-source.md) |
| `service/warmup` | Opt-in (`org.coldis.library.service.warm-up.enabled`, off by default): `ServiceWarmUp` routines run before the health check passes; calls must follow read paths, only the database is guarded, while `read-only-transaction` is on (the default): a read-only transaction per call, `@Transactional` methods read-only, new read-write transactions refused (entity changes are discarded, not refused); no bean is proxied; see [`doc/service-warm-up.md`](doc/service-warm-up.md) |
| `service/tiering` | Cold storage tiering: hot Postgres table in front of an S3 cold tier (archive, eviction, backfill, rehydration, scheduled on the batch service). Layered `tiering` (policy: components, properties, registry, schema) → `tiering/repository` (access: hot tier JDBC, tiered reads, S3/folder/memory stores) → `tiering/model` (definitions, keys, column values, codec and key-layout SPIs); nothing lower imports anything higher. See [`doc/cold-storage-tiering.md`](doc/cold-storage-tiering.md) |
| `service/http` | Request deadline filter, request threads floor, and `ClientIpAddressResolver`: the client IP address, read from the client IP address header (`X-Forwarded-For` by default) only when the connection comes from a trusted proxy (`org.coldis.library.service.client-ip-address.*`; no proxy trusted by default, an invalid range fails the startup), walked right to left, never returning header text that is not an IP address literal; opt-in, off by default: `validate-trusted-proxy-address-ranges` fails the startup unless the ranges are configured and all non-public (private, loopback, link-local, unique local), `reject-trusted-proxy-addresses` returns null instead of an address in the trusted ranges (also per call); ranges set after a validation are validated too |
| `service/aspectj`, `transaction` | Aspects and transaction helpers |
| `service/cache`, `security`, `health`, `controller`, `http`, `localization`, `properties`, `resources`, `serialization`, `helper` | Cross-cutting service infrastructure |
| `service/installer` | `DataInstaller`: installs `install/data/*.json` data sets through the services' REST operations on startup or on request; data sets can include JSON from other resources (`${json:...}`, `"$include"`), see [`doc/data-installer-includes.md`](doc/data-installer-includes.md); one installation of a data set at a time across instances (lock: skip the same content, wait for other content, by default), object versions and installation events, see [`doc/data-installer-lock-and-versions.md`](doc/data-installer-lock-and-versions.md) |
| `service/serialization` (`ControllerExceptionHandler`) | Exceptions to `SimpleMessage[]` responses; `org.coldis.library.service.exception.expose-details=false` (default `true`) hides unexpected and integration error text behind a logged reference; `...exception.hide-details-paths` (comma-separated path patterns, default none, an invalid one fails the startup) does the same on matching request paths only, see [`doc/controller-exception-handler.md`](doc/controller-exception-handler.md) |
| `src/main/java/org/springframework/boot/autoconfigure/jms` (outside the coldis root) | Override of Spring Boot's JMS auto-configuration |

Depends on: `core`, `dto`, `service-client`, `serialization` (optional), `persistence` (optional), `test` (test). Used by the services built on these libraries; no other coldis library depends on it.

## Commands

```bash
mvn clean install -Dnet.bytebuddy.experimental=true > build.log 2>&1
mvn test -Dnet.bytebuddy.experimental=true -Dtest=<Class> > test.log 2>&1
```

Send Maven output to a file and read it afterwards; don't pipe it through `grep`/`tail`.
Tests start their own containers through `coldis-library-java-test` (Testcontainers), so Docker must
be running.

## Gotchas

- **`-Dnet.bytebuddy.experimental=true`** is needed on a JVM newer than Byte Buddy supports (Java 25
  locally): `hibernate-enhance-maven-plugin` fails without it. Don't work around it by switching
  `JAVA_HOME`. The release plugin already passes the flag.
- **Never limit JMS load with listener threads** (`listener.executor.concurrency*`, `core-size*`,
  `unbounded=false`, all deprecated): they limit polling consumers, which can starve or stop every
  listener until a restart. The listener executor is an unbounded cached pool by default; bound
  concurrent handlers with `listener.bulkhead.*`. The bulkhead and remoting-threads multipliers
  multiply the [CPU source](doc/cpu-source.md) (`org.coldis.library.service.cpus`, else the cgroup quota): see
  [`doc/jms-threads.md`](doc/jms-threads.md).
- **AspectJ compile-time weaving** (from the parent pom): `@Transactional` and the other aspects
  work on private methods and self-calls. Run through `test`/`install`, not a bare
  `surefire:test` after `test-compile`.
- **This is a library.** Every change ships to every consumer on their next version bump. Keep
  public APIs and defaults backward compatible, or name the break in the PR description.
- **Releases are local:** `mvn release:prepare release:perform`. The release plugin skips tests,
  so run the full suite first and never release with failing tests. Release upstream libraries
  before the ones that depend on them, then bump the version in the consumers.

## Conventions

Code:
- No `var`, and no single-letter, abbreviated or dummy names, including lambda parameters,
  exceptions and loop counters.
- One exit point per method. Only a trivial guard clause may return early; no `break`/`continue`.
- Order methods callees before callers.
- Business logic goes in `*ServiceComponent`. A `*Service` only holds endpoint (HTTP/JMS) logic.
- Use `DateTimeHelper.getCurrentLocalDate[Time]()`, never `LocalDate[Time].now()`. Use
  `BigDecimal` for money, rates and percentages.
- Don't swallow exceptions to fail open.
- JSONB-persisted classes: removing a getter or setter, renaming one, or changing a field's type
  silently loses stored data. Keep the old name with `@JsonProperty` or a compatible setter, and
  give new fields a default that applies when old records lack them.
- Put JPA and Jackson annotations (`@Id`, `@Column`, `@JsonView`, `@Transient`, …) on the getter,
  not the field.
- Log with SLF4J (`LOGGER`), never `System.out`. Keep diagnostic logs at `debug`.
- Never hand-edit generated code. Change the source and regenerate.

Tests:
- No Mockito. Build real objects and go through real Spring beans and containers.
- Don't split the Spring test context (`@TestPropertySource`, `@MockBean`, `@DirtiesContext`, …).

Git:
- Branch names start with `feature/`, `bugfix/` or `hotfix/`.
- Stage explicit paths, not `-A`.

## Workspace

This repository expects the internal code-reviewer repository (`<code-reviewer>` below) checked out
next to it; clone it from the internal Git host if it's missing. The review gates and the local
review both live in it.

## Review

The gates are those of `src/agents/review/review.toml`, read from master, so a branch can't
weaken its own review: `security`, `service-business`, `service-architecture`, `service-coding`,
`service-test`, all mandatory (no `infrastructure`: a library has no deployment module). What
each gate stops: `<code-reviewer>/local-review/GATES.md`. The service gates were
written for application services: rules about client/common/test subprojects, generated clients,
integration services, service tiers or migrations apply here only where this library has that
concept. The PR description is what the gates read as intent: name every default, limit or
behaviour you change there.

Before pushing, run the local review: follow
`<code-reviewer>/local-review/REVIEW.md`. It ends with
`local-check attest`. Push only when the developer asks.
