# AGENTS.md

Guidance for AI coding agents working in this repository: what you need to change code safely.

## What this is

The FAF matchmaker service: a Quarkus service that runs the players' parties and the matchmaker queues, matches the
searching parties, and has the game service lock the players and launch the matched games. It talks to clients (through
the lobby gateway) and to other services only over RabbitMQ, and reads queues, map pools and ratings from the FAF
MariaDB database. Most of the matchmaking is ported from the Python server's `LadderService`; doc comments say which
Python class a port follows. See `README.md` for the architecture and the message flow.

## Commands

Use the Gradle wrapper (`./gradlew` on POSIX, `.\gradlew.bat` on Windows).

| Task                                    | Command                                                                        |
|:----------------------------------------|:-------------------------------------------------------------------------------|
| Compile (runs Error Prone and NullAway) | `./gradlew compileJava compileTestJava`                                        |
| Run all tests                           | `./gradlew test`                                                               |
| Run one test class                      | `./gradlew test --tests 'com.faforever.server.matchmaker.MatchmakerQueueTest'` |
| Skip tests tagged `integration`         | `./gradlew test -PskipIntegrationTests`                                        |
| Full build                              | `./gradlew build`                                                              |
| Dev mode                                | `./gradlew quarkusDev` (needs MariaDB and RabbitMQ, see `application.yml`)     |

Dev Services are disabled (`quarkus.devservices.enabled: false`) outside the `devservices` profile, so dev mode connects
to the database and broker configured by the `LOBBY_DATABASE_*`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` and
`RABBITMQ_*` environment variables, by default on `localhost` (for example from the FAForever gitops-stack Tilt setup).

## Layout

All code is in `src/main/java/com/faforever/server/`:

- `party/`: online players, sessions and parties (`PartyMemberRegistry`, `Party`, `Party.Player`), and `PartyEvent`s
  in `party/event`.
- `matchmaker/`: the queues (`MatchmakerQueueRegistry`, `MatchmakerQueue`), player locks (`PlayerLocker`), game
  launches (`MatchLauncher`, `MapSelector`), the per-player message ordering (`PlayerMessageQueues`) and the qualified
  executors with their producers. `matchmaker/algorithm/` has the matchmakers (`StableMarriageMatchmaker` for 1v1,
  `TeamMatchmaker` for teams, picked by `MatchmakerSelector`).
- `message/client/`: the client wire format (`MatchmakerMessage`, `PartyMessage`, `VetoMessage`).
  `message/service/`: messages exchanged with other services and the outbound envelope (`OutboundLobbyMessage`,
  `OutboundTarget`). `message/utility/`: `LobbySchemaRegistrar`.
- `domain/`: JPA entities of the FAF database and `DataStores`.
- `config/`: `MatchmakerProperties` (`faf.matchmaker.*`).
- `interceptor/`: the MDC interceptor (`cdi/`) and the RabbitMQ outgoing interceptors (`message/`) that set `reply-to`,
  persistence and expiration on lock and launch requests.
- `micrometer/`, `jackson/`, `time/`: meter tag resolvers, Jackson customization and the `InstantSource` producer.

Tests are in `src/test/java/com/faforever/server/`, in the same package as the class under test. `testutil/` has
`ManualInstantSource`, `CallerThreadExecutorService`, `HeldExecutorService` and `ManualScheduledExecutorService` for
deterministic time and threading. Keep a test-only bean that replaces a real one as a static nested class of the test
that uses it.

## Code conventions

- **Null safety is a compile error.** NullAway runs in JSpecify mode with `onlyNullMarked`. There is no
  `module-info.java`: every package has a `package-info.java` annotated `@NullMarked`, so add one to each new package,
  main or test. Mark nullable fields, parameters and returns with `org.jspecify.annotations.Nullable` (for nested
  types: `Outer.@Nullable Inner`).
- **Dependencies** go in `gradle/libs.versions.toml`, then `build.gradle.kts`. Leave out the version for anything the
  Quarkus BOM manages. Renovate handles version bumps.
- **Modern Java 25.** Use records, sealed types, pattern matching, unnamed variables (`_`), `ScopedValue`, stream
  gatherers and virtual threads. Write doc comments as Markdown `///` comments (`[Type]`, `[#method]`, `` `code` ``),
  not `/** */`.
- **Comments.** Keep them minimal. Don't restate what the code or a name already says. Comment to explain why: the
  reason behind complicated logic, a contract callers rely on (locks held, ordering, what a return value means), or a
  library's, the game service's or the Python server's behaviour that the code depends on and that isn't obvious from
  it.
- **Threading.**
    - `Party` membership is only read and changed with the party lock held (`Party.withLock`).
    - `PartyMemberRegistry` changes a player's entry atomically with `ConcurrentHashMap.compute`; a player's sessions
      and primary session are guarded by the player's monitor.
    - A `MatchmakerQueue`'s searches, pop scheduling and closing are guarded by its queue lock. Don't call out to the
      game service or block with it held: launches run on the `@MatchLaunchExecutor` and potential match simulations
      on the `@PotentialMatchExecutor`.
    - Matchmaking requests go through `PlayerMessageQueues`, which handles one player's messages in order and
      different players' in parallel, because joining a queue blocks on the game service's lock answers.
    - Executors and schedulers are produced with qualifiers (`@QueuePopScheduler`, `@GameServiceTimeoutScheduler`,
      `@PlayerMessageExecutor`, ...) so tests can replace them. Inject them; don't create executors in beans.
- **Lombok.** Use `@Slf4j`. `lombok.config` renames the logger field to `LOG`, so log with `LOG.info(...)`.
- **CDI.** Prefer constructor injection and `final` fields. Use `@Produces` methods for shared objects (see
  `InstantProducer` and the executor producers). `MatchmakerQueue`, `Party` and `Party.Player` are `@Dependent` beans
  created through factories (`MatchmakerQueueFactory`, `PartyMemberFactory`, which hands the setup in through a
  `ScopedValue`); destroy them through the factory so their `@PreDestroy` runs. Communicate between components with
  CDI events (`PartyEvent`, `MatchFoundEvent`, `QueueUpdateEvent`) where the existing code does.
- **Persistence.** The only configured datasource and persistence unit is `faf-lobby` (`DataStores.FAF_LOBBY`), the FAF
  MariaDB database. There is no default one. Its schema belongs to [faf-db](https://github.com/FAForever/db)
  (`faforever/faf-db-migrations`): this service never migrates it (Flyway is inactive for it) and Hibernate must not
  manage it. `DataStores.MATCHMAKER_SNAPSHOTS` names a planned PostgreSQL snapshot database that isn't configured yet
  (no datasource, no migrations); the PostgreSQL and Flyway dependencies are in the build for it.

  Annotate every entity and mapped superclass with `@PersistenceUnit(DataStores...)` (`io.quarkus.hibernate.orm`), every
  repository with
  `@Repository(dataStore = DataStores...)`, and qualify injected `DataSource`s (`@io.quarkus.agroal.DataSource(...)`)
  and sessions. In `application.yml` write the names quoted (`'"faf-lobby"'`): Dev Services sets the quoted keys, and
  SmallRye drops settings under the unquoted ones. Repositories are Jakarta Data interfaces (`@Repository`,
  implemented by `quarkus-data-processor`). Lookups that rarely change are cached with `@CacheResult` (caches
  configured under `quarkus.cache` in `application.yml`).
- **Jackson 3** (`tools.jackson.*` packages, not `com.fasterxml.jackson.databind`; annotations are still
  `com.fasterxml.jackson.annotation`). The wire format is snake_case for `LobbyMessage`s. Client message types are
  chosen by `@JsonTypeInfo` / `@JsonSubTypes` on the sealed hierarchies, and `LobbySchemaRegistrar` generates the
  published schemas from those same annotations. A new command in an existing `Client` or `Server` hierarchy only
  needs its `@JsonSubTypes` entry to get a schema; a new hierarchy also has to be registered in `LobbySchemaRegistrar`.
- **Configuration.** Matchmaker settings live in `MatchmakerProperties` (`@ConfigMapping(prefix = "faf.matchmaker")`),
  which documents them and holds their defaults; add new ones there and to `application.yml` with an environment
  variable (`${ENV_VAR:default}`). Other settings are read with `@ConfigProperty`. Exchange names, the instance id and
  the routing keys live under `reference.faf` (`reference.faf.lobby-exchange`, `reference.faf.client-exchange`,
  `reference.faf.instance-id`, `reference.faf.routing-key.*`, one key per channel), so channels reference them from one
  place. Change a routing key there, not in the channel definition.
- **Metrics.** Meter names use the `faf.` prefix (for example `faf.players` with a `state` tag, or
  `faf.matchmaker.matches` with `queue` and `status` tags).

## Testing conventions

- For a single bean, use `@QuarkusComponentTest` with `@InjectMock` for collaborators and `@TestConfigProperty` for
  config. When time matters, produce a `ManualInstantSource` and advance it; when threading matters, produce a
  `CallerThreadExecutorService`, `HeldExecutorService` or `ManualScheduledExecutorService` for the qualified executor so
  tasks run deterministically.
- The matchmaker algorithms are tested directly with the searches in `TestSearches`.
- The scheduler is disabled in the `%test` profile. Call the scheduled methods directly when a test needs them.
- The wire formats are pinned by tests; keep them passing and add a case for a new or changed message:
    - `MessageSerializationTest` pins the client wire format (`LobbyMessage`).
    - `ServiceMessageSerializationTest` pins the JSON exchanged with other services (the game service's lock and launch
      messages, sessions, rating updates); when it fails, another service would see the change.
    - `LobbySchemaRegistrarTest` checks client messages against the published inbound schemas, and the application's own
      message types, serialized with its `JsonMapper`, against the outbound schemas.
- There are no integration tests yet. The `%test` profile already defines the channels of a RabbitMQ test client
  (`test-lobby`, `test-client`, `test-lobby-messages`, `test-client-messages`), the test profile is
  `test,devservices` (Dev Services MariaDB and RabbitMQ, Docker required), and `build.gradle.kts` excludes tests tagged
  `integration` with `-PskipIntegrationTests`. `PartyMemberRegistryTestAccess` (in the `party` test package) exposes
  the registry's sessions and players to tests outside the package.
- Use JUnit, Mockito, Hamcrest and JSONAssert. The Mockito inline agent is attached by `build.gradle.kts`.

## Things to keep in sync

- **RabbitMQ channels:** `application.yml` is the source of truth for exchanges, queues and routing keys. Queues the
  instances share are named `matchmaker.<purpose>.shared`, durable, not exclusive or auto-delete, with
  `consumer-exclusive: true` (single active consumer). Per-instance queues are named
  `matchmaker.<purpose>.${reference.faf.instance-id}`, exclusive and auto-delete. Channel names in `@Incoming`,
  `@Outgoing`, `@Channel` and the interceptors' `@Identifier` must match the channel keys there. The lock and launch
  request interceptors read the response queue names from the `player-lock-response` and `game-launch-response`
  channels, so rename them together.
- **Timeouts:** lock and launch requests expire after `faf.matchmaker.lock-request-timeout` and
  `faf.matchmaker.launch.request-timeout`, the same times the matchmaker waits for the answer. Keep
  `faf.matchmaker.lock-renewal-interval` well below `faf.matchmaker-lock-duration`.
- **Client messages:** when you add or change a message type, update `MessageSerializationTest` and
  `LobbySchemaRegistrarTest`.
- **Service messages:** when you add or change a message exchanged with another service, update
  `ServiceMessageSerializationTest`, and coordinate the change with the service on the other side (mostly the game
  service).
