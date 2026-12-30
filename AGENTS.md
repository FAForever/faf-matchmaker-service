# AGENTS.md

Guidance for AI coding agents working in this repository: what you need to change code safely.

## What this is

## Commands

Use the Gradle wrapper (`./gradlew` on POSIX, `.\gradlew.bat` on Windows).

| Task                                    | Command                                                                                |
|:----------------------------------------|:---------------------------------------------------------------------------------------|
| Compile (runs Error Prone and NullAway) | `./gradlew compileJava compileTestJava`                                                |
| Run all tests                           | `./gradlew test`                                                                       |
| Run one test class                      | `./gradlew test --tests 'com.faforever.server.game.GameRegistryTest'`                  |
| Skip the integration tests (no Docker)  | `./gradlew test -PskipIntegrationTests`                                                |
| Full build                              | `./gradlew build`                                                                      |
| Dev mode                                | `./gradlew quarkusDev` (needs MariaDB, PostgreSQL and RabbitMQ, see `application.yml`) |

Dev Services are disabled (`quarkus.devservices.enabled: false`), so dev mode connects to the databases and broker
configured by the `LOBBY_DATABASE_*` (MariaDB), `SNAPSHOT_DATABASE_*` (PostgreSQL) and `RABBITMQ_*` environment
variables, with `DATABASE_USERNAME` and `DATABASE_PASSWORD` shared by both databases, by default on `localhost` (for
example from the FAForever gitops-stack Tilt setup).

## Layout

All code is in `src/main/java/com/faforever/server/`:

    - 

Tests are in `src/test/java/com/faforever/server/`, in the same package as the class under test. `testutil/` has
`ManualInstantSource`, `CallerThreadExecutorService` and `ManualScheduledExecutorService` for deterministic time and
threading. Keep a test-only bean that replaces a real one as a static nested class of the test that uses it, so the integration tests don't pick it up.

## Code conventions

- **Null safety is a compile error.** NullAway runs in JSpecify mode with `onlyNullMarked`. There is no
  `module-info.java`: every package has a `package-info.java` annotated `@NullMarked`, so add one to each new package,
  main or test. Mark nullable fields, parameters and returns with `org.jspecify.annotations.Nullable` (for nested
  types: `Outer.@Nullable Inner`).
- **Dependencies** go in `gradle/libs.versions.toml`, then `build.gradle.kts`. Leave out the version for anything the
  Quarkus BOM manages. Renovate handles version bumps.
- **Modern Java 25.** Use records, sealed types, pattern matching, unnamed variables (`_`), `ScopedValue`, stream
  gatherers and virtual threads (`@RunOnVirtualThread` on message handlers). Write doc comments as Markdown `///`
  comments (`[Type]`, `[#method]`, `` `code` ``), not `/** */`.
- **Comments.** Keep them minimal. Don't restate what the code or a name already says. Comment to explain why: the
  reason behind complicated logic, a contract callers rely on (locks held, ordering, what a return value means), or a
  library's or the game's behaviour that the code depends on and that isn't obvious from it.
- **Threading.** `Party` state is only read and changed with the party lock held. `PartyMemberRegistry` changes states atomically per party. Keep new state behind the same guard as the state it belongs with.
- **Lombok.** Use `@Slf4j`. `lombok.config` renames the logger field to `LOG`, so log with `LOG.info(...)`.
- **CDI.** Prefer constructor injection and `final` fields. Use `@Produces` methods for shared objects (see
  `InstantProducer`). Communicate between components with the CDI events in
  `party/event` rather than direct calls where the existing code does.
- **Persistence.** There are two named datasources and persistence units, and no default one (names in `DataStores`
  in `domain/`):
    - `faf-lobby` (`DataStores.FAF_LOBBY`), the FAF MariaDB database. Its schema belongs to
      [faf-db](https://github.com/FAForever/db) (`faforever/faf-db-migrations`): this service never migrates it (Flyway
      is inactive for it) and Hibernate must not manage it. If you need a newer schema, raise
      `faf.minimum-database-version`.
    - `matchmaker-snapshots` (`DataStores.MATCHMAKER_SNAPSHOTS`), the service's own PostgreSQL database for the matchmaker snapshots.
      This repository owns its schema: Flyway applies the migrations in `src/main/resources/db/matchmaker-snapshots` at
      startup. Change it only with a new migration (`V<n>__<description>.sql`), never by editing an applied one.

  Annotate every entity and mapped superclass with its `@PersistenceUnit(DataStores...)` (`io.quarkus.hibernate.orm`),
  every repository with `@Repository(dataStore = DataStores...)`, and qualify injected `DataSource`s
  (`@io.quarkus.agroal.DataSource(...)`) and sessions. In `application.yml` write the names quoted (`'"faf-lobby"'`,
  `'"matchmaker-snapshots"'`): Dev Services sets the quoted keys, and SmallRye drops settings under the unquoted ones.
  Repositories are Jakarta Data interfaces (`@Repository`, implemented by `quarkus-data-processor`).
  Lookups that rarely change are cached with `@CacheResult` (caches configured under `quarkus.cache` in
  `application.yml`).
- **Jackson 3** (`tools.jackson.*` packages, not `com.fasterxml.jackson.databind`; annotations are still
  `com.fasterxml.jackson.annotation`). The wire format is snake_case for `LobbyMessage`s. Client
  message types are chosen by `@JsonTypeInfo` / `@JsonSubTypes` on the sealed hierarchies, and `LobbySchemaRegistrar`
  generates the published schemas from those same annotations. A new command in `LobbyMessage.Client` or
  `LobbyMessage.Server` only needs its `@JsonSubTypes` entry to get a schema; a new hierarchy also has to be registered
  in `LobbySchemaRegistrar`.
- **Configuration.** Settings are read with `@ConfigProperty`. Add new `faf.*` settings to `application.yml` with an
  environment variable and default (`${ENV_VAR:default}`). Exchange names, the instance id and the routing keys live
  under
  `reference.faf` (`reference.faf.lobby-exchange`, `reference.faf.client-exchange`, `reference.faf.instance-id`,
  `reference.faf.routing-key.*`, one key per channel), so channels reference them from one place. Change a routing
  key there, not in the channel definition.
- **Metrics.** Meter names use the `faf.` prefix (for example `faf.players` with a `state` tag).

## Testing conventions

- For a single bean, use `@QuarkusComponentTest` with `@InjectMock` for collaborators and `@TestConfigProperty` for
  config. When time matters, produce a `ManualInstantSource` and advance it; when threading matters, produce a
  `CallerThreadExecutorService` or `ManualScheduledExecutorService` so tasks run deterministically.
- The scheduler is disabled in the `%test` profile. Call the scheduled methods directly when a test needs them.
- The wire formats are pinned by tests; keep them passing and add a case for a new or changed message:
    - `MessageSerializationTest` pins the client wire format (`LobbyMessage`).
    - `ServiceMessageSerializationTest` pins the JSON exchanged with other services; when it fails, another service
      would see the change.
    - `LobbySchemaRegistrarTest` checks client messages against the published inbound schemas, and the application's own
      message types, serialized with its `JsonMapper`, against the outbound schemas.
    - `MatchmakerSnapshotSerializationTest` pins the stored `PartySnapshot` JSON. A release restores the snapshots the release
      before it wrote, so add new components as nullable, or raise `MatchmakerSnapshotRecorder.FORMAT_VERSION` (snapshots in
      another format are discarded, not restored).
- For behaviour across RabbitMQ and the database, write a `@QuarkusTest` in the `integration` package: annotate it with
  `@WithTestResource(FafDbMigrationResource.class)` and extend `IntegrationTestBase` (Dev Services provide MariaDB,
  PostgreSQL and RabbitMQ; Quarkus starts once for all classes).
    - Each test starts from `src/test/resources/db/integration-test-data.sql` (keep it minimal; fixed IDs at the top)
      and
      ends with `integration-test-cleanup.sql`. When the test data covers a new table, add it to the cleanup script.
      `TestDatabase.cleanUp` also empties the matchmaker snapshot table.
    - Drive the app from the outside with `RabbitMQTestClient` (its channels are in the `%test` profile) and pick
      messages by routing key; `next` drops every message before the match, so take messages in the order they are sent.
      Use the `IntegrationTestBase`
      helpers: `connect`/`disconnect`, `send(...)` with a `ClientMessageCase`, `nextOutbound(...)`,
      `nextLobbyMessage(...)`,
      `testDatabase.exists(...)` and `eventually()` (never sleep). Always open sessions through `connect`: sessions
      and parties stay in memory for the whole run, and the base class closes every game, frees every
      player and ends the sessions after each test.
    - `PartyRegistryTestAccess` (test sources, in the `party` packages) expose the
      package-private registries to the integration tests.
    - `MessageRoutingIntegrationTest` covers exchanges, routing keys and message properties, one class per handler
      covers
      each message's happy path, and `ServiceContractIntegrationTest` pins the JSON other services see. The client
      contract (published JSON schemas) is checked in `LobbySchemaRegistrarTest`; add a case there for a new or changed
      message.
- Use JUnit 6, Mockito, Hamcrest and JSONAssert. The Mockito inline agent is attached by `build.gradle.kts`.

## Things to keep in sync

- **RabbitMQ channels:** `application.yml` is the source of truth for exchanges, queues and routing keys. Incoming
  queues are named `game.<purpose>.${reference.faf.instance-id}`. A queue whose messages change a party's snapshotted
  state (`party-inbound`, `matchmaker-inbound`, `game-launch-request`) is durable, not exclusive or auto-delete, with a
  message `ttl` of `reference.faf.game-snapshot-max-age-ms`, so the messages sent while the service restarts reach the
  restored games; the others are exclusive and auto-delete. `player-session-state` doesn't need to be durable, because
  the service requests every player session at startup. Every incoming channel that reaches a game, a player or a
  session starts paused (`pausable` with `~: true` and `initially-paused: true`) and is listed in
  `GameSnapshotRestorer.PAUSED_CHANNELS`, which resumes it after the restore; startup fails if a listed channel isn't
  pausable. Channel names in
  `@Incoming`, `@Outgoing`, `@Channel` and the interceptors' `@Identifier` must match the channel keys there.
- **Client messages:** when you add or change a message type, update `MessageSerializationTest` and
  `LobbySchemaRegistrarTest`.
- **Service messages:** when you add or change a message exchanged with another service, update
  `ServiceMessageSerializationTest`, and coordinate the change with the service on the other side.