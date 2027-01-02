# FAF Matchmaker Service

[![Build Status](https://github.com/FAForever/faf-matchmaker-service/actions/workflows/build.yaml/badge.svg)](https://github.com/FAForever/faf-matchmaker-service/actions/workflows/build.yaml)

The **FAF Matchmaker Service** is a backend microservice within
the [Forged Alliance Forever (FAF)](https://www.faforever.com/) ecosystem. It runs the **parties** players search
with and the **matchmaker queues** (ladder): it matches the searching parties, chooses the map and asks the
[game service](https://github.com/FAForever/faf-game-service) to **launch the game**. It communicates exclusively over
**RabbitMQ** and reads its configuration (queues, map pools, ratings) from the FAF database.

Most of the matchmaking logic is ported from the Python
[server](https://github.com/FAForever/server)'s `LadderService`.

---

## Table of Contents

- [Core Responsibilities](#core-responsibilities)
- [Architecture](#architecture)
    - [Players, Sessions & Parties](#players-sessions--parties)
    - [Matchmaker Queues](#matchmaker-queues)
    - [Matchmaking Algorithms](#matchmaking-algorithms)
    - [Player Locks](#player-locks)
    - [Launching Matches](#launching-matches)
    - [Potential Matches](#potential-matches)
    - [Metrics](#metrics)
- [RabbitMQ Messaging & Client Communication](#rabbitmq-messaging--client-communication)
    - [Inbound Channels](#inbound-channels)
    - [Outbound Channels](#outbound-channels)
    - [Message Routing & Targeting](#message-routing--targeting)
    - [Schema Registration](#schema-registration)
- [Client Commands](#client-commands)
- [Technology Stack](#technology-stack)
- [Configuration](#configuration)
    - [Profiles](#profiles)
    - [Environment Variables](#environment-variables)
    - [Database Version Check](#database-version-check)
- [Building & Running](#building--running)

---

## Core Responsibilities

1. **Parties**: Tracks the online players and their sessions, and lets them invite each other into parties, kick
   members, leave and choose the factions they play.
2. **Matchmaker Queues**: Loads the enabled queues from the FAF database, lets party owners start and stop searching in
   them, and keeps the clients up to date on each queue's searching players and next pop.
3. **Matchmaking**: At every pop, matches the searching parties with the queue's matchmaker (stable marriage for 1v1,
   the team matchmaker for everything else).
4. **Player Locks**: Locks the searching players in the game service, so they can't host or join another game while
   they search.
5. **Game Launches**: Chooses the map from the queue's map pools and asks the game service to launch the game, then
   records it as a game of the queue.
6. **Potential Matches**: Tells parties that aren't searching whether they would likely be matched if they joined a
   queue now.
7. **Dynamic Schema Registration**: Generates and distributes JSON schemas for its client commands on startup.

---

## Architecture

The service is event-driven, built on **Quarkus** and **SmallRye Reactive Messaging**. All player, party and queue state
lives in memory.

```
        +----------------------+                      +----------------------+
        |  FAF Lobby Gateway   |                      |  FAF Game Service    |
        | (clients, sessions)  |                      | (locks, launches)    |
        +----------+-----------+                      +----------+-----------+
                   |                                             ^
   RabbitMQ (matchmaker/party commands, sessions)     RabbitMQ (lock and launch requests,
                   |                                  responses and launch results)
                   v                                             |
+------------------------------------------------------------------------------------+
|                              FAF Matchmaker Service                                |
|                                                                                    |
|  +-------------------------+      +--------------------------+                     |
|  | PartyMemberRegistry     |      | MatchmakerMessageHandler |                     |
|  | (sessions, parties,     |      |  -> PlayerMessageQueues  |                     |
|  |  ratings)               |      |     (per player order)   |                     |
|  +-----------+-------------+      +------------+-------------+                     |
|              | PartyEvent                      |                                   |
|              v                                 v                                   |
|  +------------------------------------------------------------+   +-------------+  |
|  | MatchmakerQueueRegistry (queues, lock renewal, updates)    |-->| PlayerLocker|--+--> player.lock.request
|  |   MatchmakerQueue (one per queue, own pops)                |   +-------------+  |
|  |     - Matchmaker (StableMarriage / Team)                   |                    |
|  |     - potential match simulations                          |   +-------------+  |
|  |     - MatchLauncher  -> MapSelector                        |-->| game launch |--+--> game.launch.request
|  +------------------------------------------------------------+   +-------------+  |
+------------------------------------------------------------------------------------+
            |                                             |
            v                                             v
   MariaDB (faf_lobby: queues, map pools,        client-message exchange
   ratings, matchmaker queue games)              (search_info, match_found, ...)
```

### Players, Sessions & Parties

`PartyMemberRegistry` owns the online players and their sessions:

- **Startup Recovery**: On startup it sends a session inquiry over `player-session-request` (routing key
  `player.session.request`), so the lobby gateway reports all currently active client sessions.
- **Session Registration**: Listens on `player-session-state` (routing key `player.session.update`) for `new`,
  `existing` and `gone` sessions. A player's first session loads their name, clan tag and leaderboard ratings from the
  FAF database; their last session leaving removes them.
- **Session Expiration**: A scheduled task runs every minute (`removeExpiredSessions`) to remove sessions that exceeded
  their time-to-live.
- **Primary Session**: Each player has a primary session, the one their games are launched in: the session they joined
  their party with or, for the party owner, the one they last started searching with.
- **Rating Updates**: Listens on `rating-updates` (routing key `success.rating.update`) for the ratings
  faf-rating-service saved after a rated game, and updates the online player's rating on that leaderboard.

Every player owns a party of their own and is in exactly one party at a time. The owner of a party can invite players
(unless the recipient has them as a foe), and an invited player joins by accepting. Leaving or being kicked puts the
player back into their own party. Each member chooses the factions they are willing to play. Every change sends the
members an `update_party` message and fires a `PartyEvent`, which removes the party from all queues.

### Matchmaker Queues

`MatchmakerQueueRegistry` loads the enabled queues (`matchmaker_queue`) with their featured mod, leaderboard (and its
chain of initializer leaderboards) and parameters, every `faf.matchmaker-queue.refresh-period`. A queue whose settings
changed is recreated, and a queue that was disabled or removed is closed.

Each `MatchmakerQueue` pops on its own, every `faf.matchmaker.pop-interval` after the previous pop finished. At each pop
it runs its matchmaker over the searching parties, launches the matches it found, and counts a failed matching attempt
for every other search, which widens what it accepts at the next pop.

A search's rating comes from the queue's leaderboard. A player without a rating there starts from their rating on the
leaderboard's initializer (with an increased deviation), or from the initial rating (1500 ± 500).

Only the owner of a party can start or stop its search. A party can search in several queues at once; once it is
matched in one, it stops searching in the others. Queue changes are sent to all clients as `matchmaker_info`, batched by
a scheduled task every second (`sendMatchmakerQueueUpdates`).

### Matchmaking Algorithms

`MatchmakerSelector` picks the matchmaker by the queue's team size, as the Python server does:

- **`StableMarriageMatchmaker`** (1v1): pairs the searches by TrueSkill match quality with the stable marriage
  algorithm. A search accepts lower quality the more matching attempts it failed (search expansion), with separate
  expansion settings for newbies and top players. Newbies are matched as if their rating moved from
  `newbie-base-mean` to their real mean over their first games.
- **`TeamMatchmaker`** (everything else): sorts the searches by rating, builds candidate games from each search and its
  rating neighbours, splits each into two balanced teams (Karmarkar-Karp), rates them by fairness, rating spread, time
  waited and a minority bonus for searches far from the queue's rating peak, and greedily takes the best
  non-overlapping games above the minimum quality.
- `BucketTeamMatchmaker`, the Python server's older team matchmaker, is also ported but not selected.

The settings of all three are under `faf.matchmaker` (see `MatchmakerProperties`), with the Python server's defaults,
and the TrueSkill environment under `faf.matchmaker.trueskill` matches the rating service's.

### Player Locks

`PlayerLocker` asks the game service to lock the players for matchmaker games (`player.lock.request`) for
`faf.matchmaker-lock-duration`. While locked, the game service doesn't let them host, join or be launched into any
other game. Launching a matchmaker game consumes the locks of its players.

- Starting a search locks every party member first. If the game service refuses or doesn't answer within
  `faf.matchmaker.lock-request-timeout`, the party doesn't join the queue and its members are told with `search_info`.
- The locks of the searching players are renewed every `faf.matchmaker.lock-renewal-interval`. A party whose lock the
  game service refuses to renew (the player joined another game meanwhile) stops searching.
- Players who neither search in any queue nor are in a match being launched are released.

Lock requests carry this instance's lock response queue as `reply-to` and expire once the matchmaker stops waiting for
the answer, so the game service never grants a lock nobody waits for.

A matchmaking request is handled on `PlayerMessageQueues`: each player's messages one at a time in arrival order,
different players' in parallel, so waiting for a lock only holds up that player.

### Launching Matches

For each match, the queue sends `match_found` to its players and `MatchLauncher` launches its game on a virtual thread:

1. **Map**: `MapSelector` picks the first of the queue's map pools whose rating bounds cover the players' mean (or
   min/max, `faf.matchmaker.maps.map-pool-rating`) displayed rating, then a map weighted by its pool weight. The weight
   of maps the players played recently in this queue moves to maps they didn't play. Pool entries with map generator
   parameters get a freshly generated Neroxis map name.
2. **Request**: The game is titled after its teams (`Alice Vs Bob`, `Team CLAN Vs Team Carol`). The players get
   alternating map positions, so each player's direct opponent is the one of the same rank in the other team, with the
   pairs shuffled, and a random faction among those they chose. The request (`ServiceGameRequest`) carries the queue's
   game options from its parameters, its leaderboard and featured mod, and each player's primary session. It is sent
   on `game.launch.request`, persistent, with `reply-to` set to this service's launch response queue and expiring
   after `faf.matchmaker.launch.request-timeout`.
3. **Response**: The game service answers `Accepted` with the game id, or `Rejected`.
4. **Result**: The game service reports on `game.launch.success` or `game.launch.failure` whether every player joined
   the game. A result arriving before its launch response is kept for it. If no result arrives within
   `faf.matchmaker.launch.result-timeout`, the launch fails.
5. **Record**: A launched game is recorded in `matchmaker_queue_game`.

If the launch fails at any point, the players' locks are released and they receive `match_cancelled` (with the game id
if the game service created one).

### Potential Matches

After each pop, a queue simulates, for every party that isn't searching in it and could fill a game with the waiting
searches, whether its matchmaker would match that party if it joined. The simulations run in parallel on a fixed pool
of platform threads (one per processor); a pop while the previous round still runs skips its own. Parties whose answer
changed receive `potential_match` for the queue.

### Metrics

Meters use the `faf.` prefix and are exposed through the Prometheus registry:

- `faf.players` and `faf.sessions` (gauges of online players and sessions), `faf.parties.active` (parties by size)
- `faf.matchmaker.matches` (launched matches by `queue` and `status`: `successful`, `timed out`, `errored`)
- Timers for the scheduled tasks and message handlers (`faf.matchmaker.queue.update`, `faf.matchmaker.queue.refresh`,
  `faf.matchmaker.lock.renew`, `faf.player.session.update`, `faf.player.session.remove`,
  `faf.player.leaderboard.update`)

---

## RabbitMQ Messaging & Client Communication

All channels use one of two topic exchanges:

- **`faf-lobby`** (`reference.faf.lobby-exchange`, `LOBBY_EXCHANGE_NAME`): traffic between backend services (sessions,
  ratings, player locks, game launches, schemas).
- **`client-message`** (`reference.faf.client-exchange`, `CLIENT_EXCHANGE_NAME`): messages from clients (routing keys
  starting with `inbound.`) and messages for clients (routing key `outbound`).

The exchange names and routing keys are defined once under `reference.faf` in `application.yml`, and both the
application's channels and the test channels refer to them.

### Inbound Channels

Queues suffixed `.shared` are durable and shared between instances with a single active consumer. Queues suffixed with
the instance ID (`reference.faf.instance-id`, from `HOSTNAME`) are exclusive and auto-delete.

| Channel                | Exchange         | Queue                                       | Routing Key                                  | Description                                                          |
|:-----------------------|:-----------------|:--------------------------------------------|:---------------------------------------------|:---------------------------------------------------------------------|
| `matchmaker-inbound`   | `client-message` | `matchmaker.message.matchmaker.shared`      | `inbound.faf.matchmaker.#`                   | Client `matchmaker` commands.                                        |
| `party-inbound`        | `client-message` | `matchmaker.message.party.shared`           | `inbound.faf.party.#`                        | Client `party` commands.                                             |
| `veto-inbound`         | `client-message` | `matchmaker.message.veto.shared`            | `inbound.faf.veto.#`                         | Client `veto` commands. Declared, but no handler consumes them yet.  |
| `player-session-state` | `faf-lobby`      | `matchmaker.session.state.${instance-id}`   | `player.session.update`                      | Session lifecycle events (`new`, `existing`, `gone`).                |
| `rating-updates`       | `faf-lobby`      | `matchmaker.rating.updates.${instance-id}`  | `success.rating.update`                      | Ratings saved by faf-rating-service after a rated game.              |
| `player-lock-response` | `faf-lobby`      | `matchmaker.message.lock.response.shared`   | `reply-to`                                   | The game service's answers to player lock requests.                  |
| `game-launch-response` | `faf-lobby`      | `matchmaker.message.launch.response.shared` | `reply-to`                                   | The game service's answers to launch requests.                       |
| `game-launch`          | `faf-lobby`      | `matchmaker.message.launch.shared`          | `game.launch.success`, `game.launch.failure` | Whether a launched game started (`GameLaunchResult`).                |
| `lobby-schema-request` | `faf-lobby`      | `matchmaker.schema.request.${instance-id}`  | `schema.request`                             | Requests to resend the JSON message schemas to the `reply-to` queue. |

### Outbound Channels

| Channel                     | Exchange         | Routing Key              | Description                                                            |
|:----------------------------|:-----------------|:-------------------------|:-----------------------------------------------------------------------|
| `lobby-outbound`            | `client-message` | `outbound`               | Messages for clients: matchmaker, party and veto messages.             |
| `player-lock-request`       | `faf-lobby`      | `player.lock.request`    | Acquire or release a player's matchmaker lock (`PlayerLockRequest`).   |
| `game-launch-request`       | `faf-lobby`      | `game.launch.request`    | Launch a matched game (`ServiceGameRequest`).                          |
| `player-session-request`    | `faf-lobby`      | `player.session.request` | Requests an active session dump from the lobby gateway during startup. |
| `lobby-schema-registration` | `faf-lobby`      | `schema.update`          | Publishes the generated JSON schemas of the client commands.           |

### Message Routing & Targeting

Outbound client messages are wrapped in `OutboundLobbyMessage<T>` with one of three targets:

- **`OutboundTarget.Session(sessionId)`**: a specific client connection (e.g. the answer to a `matchmaker_info`
  request).
- **`OutboundTarget.Player(playerId)`**: all sessions of a player (e.g. `search_info`, `match_found`, `update_party`).
- **`OutboundTarget.All`**: all connected clients (e.g. the batched `matchmaker_info` queue updates).

### Schema Registration

On startup, `LobbySchemaRegistrar` reads the `@JsonTypeInfo` / `@JsonSubTypes` annotations of the message hierarchies
and generates a draft 2020-12 JSON schema per command using the Victools Schema Generator:

| Base type                  | Direction | Route        |
|:---------------------------|:----------|:-------------|
| `MatchmakerMessage.Client` | inbound   | `matchmaker` |
| `MatchmakerMessage.Server` | outbound  | `matchmaker` |
| `PartyMessage.Client`      | inbound   | `party`      |
| `PartyMessage.Server`      | outbound  | `party`      |
| `VetoMessage.Client`       | inbound   | `veto`       |
| `VetoMessage.Server`       | outbound  | `veto`       |

The schemas are published on `faf-lobby` with routing key `schema.update` on startup, and resent directly to the
`reply-to` queue (through the default exchange) whenever a request arrives on `lobby-schema-request`.
`LobbySchemaRegistrarTest` checks the messages against these schemas.

---

## Client Commands

| Route        | Inbound                                                                                                                                          | Outbound                                                                                                         |
|:-------------|:-------------------------------------------------------------------------------------------------------------------------------------------------|:-----------------------------------------------------------------------------------------------------------------|
| `matchmaker` | `game_matchmaking` (start/stop searching), `matchmaker_info` (request the queues), `is_ready_response` (ignored)                                 | `search_info`, `matchmaker_info`, `match_found`, `match_cancelled`, `potential_match`, `is_ready` (not sent yet) |
| `party`      | `invite_to_party`, `accept_party_invite`, `kick_player_from_party`, `leave_party`, `set_party_factions`, `ready_party`/`unready_party` (ignored) | `party_invite`, `update_party`, `kicked_from_party` (not sent yet)                                               |
| `veto`       | `set_player_vetoes` (not handled yet)                                                                                                            | `vetoes_changed` (not sent yet)                                                                                  |

---

## Technology Stack

- **Runtime / Framework**: [Quarkus](https://quarkus.io/) 4 (currently `4.0.1`) with Java 25 & virtual threads
- **Messaging**: RabbitMQ via SmallRye Reactive Messaging (`quarkus-messaging-rabbitmq`)
- **Persistence**: MariaDB (FAF database) via Hibernate ORM with Jakarta Data repositories (`quarkus-hibernate-orm`,
  `quarkus-data-processor`), and `quarkus-cache` for rarely changing lookups. The PostgreSQL and Flyway dependencies
  are in place for a planned snapshot database, which isn't configured yet.
- **Matchmaking**: TrueSkill via [jskills](https://github.com/gesundkrank/jskills)
- **Scheduling**: `quarkus-scheduler`
- **Serialization & Schemas**: Jackson 3 (`quarkus-jackson`) & Victools JSON Schema Generator
- **Observability**: Micrometer with Prometheus registry, SmallRye Health checks, and JSON logging
  (`quarkus-logging-json`)
- **Code Quality**: Lombok, Error Prone with NullAway (JSpecify mode)
- **Testing**: JUnit, Mockito, Hamcrest, JSONAssert and Quarkus component tests

---

## Configuration

Configuration is managed via `application.yml` and can be overridden using environment variables.

### Profiles

| Profile        | Used by                                                                       | Effect                                                                                                                    |
|:---------------|:------------------------------------------------------------------------------|:--------------------------------------------------------------------------------------------------------------------------|
| `prod`         | the packaged application                                                      | Connects to MariaDB and RabbitMQ using the environment variables below.                                                   |
| `tiltservices` | `./gradlew quarkusDev` (default: `dev,tiltservices`)                          | Same connection settings as `prod`, for the services of the FAForever gitops-stack Tilt setup.                            |
| `devservices`  | tests (`test,devservices`), or `quarkusDev -Dquarkus.profile=dev,devservices` | Starts MariaDB and RabbitMQ containers with Quarkus Dev Services (Docker required). Hibernate does not manage the schema. |
| `dev`          | `./gradlew quarkusDev`                                                        | Plain-text DEBUG logging for `com.faforever` and SmallRye RabbitMQ, SQL logging.                                          |
| `test`         | `./gradlew test`                                                              | Disables the scheduler and defines the channels of a RabbitMQ test client.                                                |

The connection settings are only set for `prod` and `tiltservices`, because Dev Services only start when they are unset.

### Environment Variables

Connections and messaging:

| Variable               | Default Value            | Description                                                                    |
|:-----------------------|:-------------------------|:-------------------------------------------------------------------------------|
| `LOBBY_DATABASE_HOST`  | `localhost`              | MariaDB (FAF database) host address                                            |
| `LOBBY_DATABASE_PORT`  | `3306`                   | MariaDB port                                                                   |
| `LOBBY_DATABASE_NAME`  | `faf_lobby`              | MariaDB database name                                                          |
| `DATABASE_USERNAME`    | `faf-matchmaker-service` | Database username                                                              |
| `DATABASE_PASSWORD`    | `banana`                 | Database password                                                              |
| `RABBITMQ_HOST`        | `localhost`              | RabbitMQ broker host                                                           |
| `RABBITMQ_PORT`        | `5672`                   | RabbitMQ broker port                                                           |
| `RABBITMQ_USER`        | `faf-matchmaker-service` | RabbitMQ username                                                              |
| `RABBITMQ_PASSWORD`    | `banana`                 | RabbitMQ password                                                              |
| `RABBITMQ_VHOST`       | `/faf-core`              | RabbitMQ virtual host                                                          |
| `HOSTNAME`             | `local`                  | Unique instance identifier (`reference.faf.instance-id`) used for queue naming |
| `LOBBY_EXCHANGE_NAME`  | `faf-lobby`              | Exchange for messages between backend services                                 |
| `CLIENT_EXCHANGE_NAME` | `client-message`         | Exchange for messages from and to clients                                      |

Matchmaker (`faf.matchmaker.*`, documented in `MatchmakerProperties`; the defaults are the Python server's):

| Variable                                                                                                                             | Default                            | Description                                                                       |
|:-------------------------------------------------------------------------------------------------------------------------------------|:-----------------------------------|:----------------------------------------------------------------------------------|
| `MATCHMAKER_POP_INTERVAL`                                                                                                            | `30s`                              | Time between a queue's pops                                                       |
| `MATCHMAKER_LOCK_REQUEST_TIMEOUT`                                                                                                    | `10s`                              | How long to wait for the game service to answer a lock request                    |
| `MATCHMAKER_LOCK_RENEWAL_INTERVAL`                                                                                                   | `20s`                              | How often the searching players' locks are renewed (locks last 1 minute)          |
| `MATCHMAKER_LAUNCH_REQUEST_TIMEOUT`                                                                                                  | `10s`                              | How long to wait for the game service to answer a launch request                  |
| `MATCHMAKER_LAUNCH_RESULT_TIMEOUT`                                                                                                   | `5m`                               | How long to wait for the game service to report whether an accepted game launched |
| `MATCHMAKER_NEWBIE_MIN_GAMES`, `MATCHMAKER_NEWBIE_BASE_MEAN`                                                                         | `10`, `500`                        | Who counts as a newbie and the mean they start from                               |
| `MATCHMAKER_TOP_PLAYER_MIN_RATING`, `MATCHMAKER_HIGH_RATED_PLAYER_MIN_RATING`                                                        | `2000`, `1400`                     | Rating thresholds for the top player search expansion and the newbie time bonus   |
| `MATCHMAKER_SEARCH_EXPANSION_*`, `MATCHMAKER_TOP_PLAYER_SEARCH_EXPANSION_*`, `MATCHMAKER_NEWBIE_SEARCH_EXPANSION_*`                  | see `application.yml`              | 1v1 search expansion per failed attempt (`_STEP`) and at most (`_MAX`)            |
| `MATCHMAKER_MINIMUM_GAME_QUALITY`, `MATCHMAKER_MAXIMUM_RATING_IMBALANCE`, `MATCHMAKER_MAXIMUM_RATING_DEVIATION`                      | `0.4`, `250`, `250`                | Team game quality limits                                                          |
| `MATCHMAKER_TIME_BONUS`, `MATCHMAKER_MAXIMUM_TIME_BONUS`, `MATCHMAKER_NEWBIE_TIME_BONUS`, `MATCHMAKER_MAXIMUM_NEWBIE_TIME_BONUS`     | `0.01`, `0.2`, `0.25`, `3.0`       | Team game quality bonus for waiting                                               |
| `MATCHMAKER_MINORITY_BONUS`, `MATCHMAKER_MINORITY_BONUS_RATING_RANGE`                                                                | `1`, `1250`                        | Team game quality bonus for searches far from the rating peak                     |
| `MATCHMAKER_MAP_POOL_RATING`                                                                                                         | `mean`                             | Which of the players' displayed ratings picks the map pool (`mean`, `min`, `max`) |
| `MATCHMAKER_ANTI_REPETITION_LIMIT`                                                                                                   | `1`                                | How many of each player's recent games of the queue count as played maps          |
| `MATCHMAKER_ANTI_REPETITION_WEIGHT_BASE_THRESHOLDS`, `MATCHMAKER_ANTI_REPETITION_REPEAT_COUNTS_FACTOR`                               | `0.75,0.5`, `0.8`                  | How a played map's weight moves to other maps                                     |
| `TRUESKILL_INITIAL_MEAN`, `TRUESKILL_INITIAL_DEVIATION`, `TRUESKILL_BETA`, `TRUESKILL_DYNAMICS_FACTOR`, `TRUESKILL_DRAW_PROBABILITY` | `1500`, `500`, `240`, `10`, `0.10` | The TrueSkill environment, the same as the rating service's                       |

### Database Version Check

The FAF database schema belongs to [faf-db](https://github.com/FAForever/db); this service never migrates it.
`faf.minimum-database-version` (currently `146`) records the schema version the service needs, and
`SchemaVersionEntity` maps the Flyway schema history, but no startup check enforces the version yet.

---

## Building & Running

### Prerequisites

- **Java 25+** (e.g., Eclipse Temurin JDK 25)
- **MariaDB** with the FAF database schema and **RabbitMQ**, either from the gitops-stack (see
  [Local Environment](#local-environment)) or as containers started by Quarkus Dev Services, which need **Docker**.
- The **game service** on the same RabbitMQ, to lock players and launch games.

### Local Environment

Use [FAForever/gitops-stack](https://github.com/FAForever/gitops-stack) to run the rest of the FAF stack (MariaDB,
RabbitMQ, the lobby server, the game service, etc.) for local development. Configure the stack to run
`faf-matchmaker-service` as **local**, so the stack does not deploy its own instance and the service started from this
repository (e.g. via `./gradlew quarkusDev`) is used instead. Refer to the gitops-stack README for how to set up the
stack and mark a service as local.

### Development Mode

Run Quarkus live-coding development mode against the gitops-stack Tilt services (profiles `dev,tiltservices`):

```bash
./gradlew quarkusDev
```

To run without the gitops-stack, start MariaDB and RabbitMQ containers with Dev Services instead (Docker required):

```bash
./gradlew quarkusDev -Dquarkus.profile=dev,devservices
```

The Dev Services MariaDB database is empty, so it has no queues until the FAF schema and data have been loaded into it.

### Running Tests

The tests are component tests (`@QuarkusComponentTest`) and plain unit tests; they need no external services.
`ManualInstantSource`, `CallerThreadExecutorService`, `HeldExecutorService` and `ManualScheduledExecutorService` make
time and threading deterministic. `MessageSerializationTest`, `ServiceMessageSerializationTest` and
`LobbySchemaRegistrarTest` pin the JSON exchanged with clients and services.

```bash
./gradlew test
```

`-PskipIntegrationTests` leaves out tests tagged `integration` (none exist yet).

### Packaging & Docker

Build a runnable jar:

```bash
./gradlew build
```

The project includes `quarkus-container-image-docker`, so a Docker image can be built as part of the Gradle build:

```bash
./gradlew build -Dquarkus.container-image.build=true
```

Dockerfiles are also provided under `src/main/docker`:

- `Dockerfile.jvm` - Standard JVM deployment image
- `Dockerfile.legacy-jar` - JVM image using the legacy jar packaging
- `Dockerfile.native` - GraalVM native binary image
- `Dockerfile.native-micro` - Native binary on a minimal base image
