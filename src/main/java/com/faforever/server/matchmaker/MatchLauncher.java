package com.faforever.server.matchmaker;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.domain.MatchmakerQueueGameEntity;
import com.faforever.server.matchmaker.algorithm.Match;
import com.faforever.server.matchmaker.algorithm.Search;
import com.faforever.server.matchmaker.algorithm.Team;
import com.faforever.server.matchmaker.dto.QueueInfo;
import com.faforever.server.matchmaker.dto.QueueMapPool;
import com.faforever.server.matchmaker.dto.QueueParams;
import com.faforever.server.matchmaker.dto.SearchRating;
import com.faforever.server.message.client.Faction;
import com.faforever.server.message.service.GameLaunchResult;
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.message.service.ServiceGameResponse;
import com.faforever.server.party.Party;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.data.Limit;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/// Launches the games of the matches a queue's matchmaker found, through the game service, ported from the Python
/// server's `LadderService.on_match_found` and `start_game`.
///
/// For each match it chooses the map and asks the game service to launch the game. The game service answers the
/// request with the id of the game it created, and later reports whether every player joined it. Telling the players
/// about the match is up to the queue, which learns from [#launch] whether the game started.
@Slf4j
@ApplicationScoped
class MatchLauncher {

    /// Launch results of games nobody waits for yet. The game service reports every game it launches, including
    /// custom games, so this only has to hold the few results that arrive before the launch response they belong to.
    private static final int MAX_UNCLAIMED_LAUNCH_RESULTS = 256;

    /// How far back played maps count against choosing them again.
    private static final Duration ANTI_REPETITION_PERIOD = Duration.ofDays(1);

    private static final Set<Faction> PLAYABLE_FACTIONS = EnumSet.of(Faction.UEF, Faction.AEON, Faction.CYBRAN,
                                                                     Faction.SERAPHIM);

    private final MatchLauncherRepository matchLauncherRepository;
    private final MapSelector mapSelector;
    private final MatchmakerProperties properties;
    private final Emitter<ServiceGameRequest> gameLaunchEmitter;
    private final InstantSource instantSource;
    private final ScheduledExecutorService scheduler;
    private final MeterRegistry meterRegistry;
    private final JsonMapper jsonMapper;

    private final Map<String, Launch> launchesAwaitingResponse = new ConcurrentHashMap<>();

    /// By game id, the launch waiting for the game's result, or the result if it arrived first. Whichever arrives
    /// second finds the other here, as only one of them can be put for a game.
    private final ConcurrentMap<Integer, PendingResult> pendingResults = new ConcurrentHashMap<>();
    /// How many of [#pendingResults] are unclaimed results. Briefly off while a result is kept or claimed.
    private final AtomicInteger unclaimedResultCount = new AtomicInteger();
    /// Numbers the results in the order they arrive, so the oldest unclaimed one can be dropped.
    private final AtomicLong resultArrivals = new AtomicLong();

    MatchLauncher(MatchLauncherRepository matchLauncherRepository, MapSelector mapSelector,
                  MatchmakerProperties properties,
                  @Channel("game-launch-request") Emitter<ServiceGameRequest> gameLaunchEmitter,
                  InstantSource instantSource, @GameServiceTimeoutScheduler ScheduledExecutorService scheduler,
                  MeterRegistry meterRegistry, JsonMapper jsonMapper) {
        this.matchLauncherRepository = matchLauncherRepository;
        this.mapSelector = mapSelector;
        this.properties = properties;
        this.gameLaunchEmitter = gameLaunchEmitter;
        this.instantSource = instantSource;
        this.scheduler = scheduler;
        this.meterRegistry = meterRegistry;
        this.jsonMapper = jsonMapper;
    }

    /// The outcome of a launch, as the Python server counts it.
    @RequiredArgsConstructor
    enum Outcome {
        SUCCESSFUL("successful"),
        /// Players didn't connect, or didn't join the game in time
        TIMED_OUT("timed out"), ERRORED("errored");

        private final String tag;
    }

    /// What came of launching a match.
    sealed interface LaunchOutcome {

        /// Every player joined the game.
        record Launched(int gameId) implements LaunchOutcome {}

        /// @param gameId the game the game service created for the match, if it got that far
        record Failed(
                @Nullable
                Integer gameId
        ) implements LaunchOutcome {}
    }

    /// One match being launched.
    private static final class Launch {

        private final QueueInfo queueInfo;
        private final Match match;
        private final String requestId = UUID.randomUUID().toString();
        /// Completed once, by whichever of the answers, results and timeouts decides the launch first
        private final CompletableFuture<LaunchOutcome> outcome = new CompletableFuture<>();
        private volatile @Nullable ScheduledFuture<?> timeout;

        private Launch(QueueInfo queueInfo, Match match) {
            this.queueInfo = queueInfo;
            this.match = match;
        }

        private Set<Integer> playerIds() {
            return match.searches()
                        .map(Search::party)
                        .map(Party::getPlayers)
                        .flatMap(Collection::stream)
                        .map(Party.Player::getId)
                        .collect(Collectors.toSet());
        }

        private void cancelTimeout() {
            ScheduledFuture<?> currentTimeout = timeout;
            if (currentTimeout != null) {
                currentTimeout.cancel(false);
            }
        }
    }

    private sealed interface PendingResult {

        record Awaited(Launch launch) implements PendingResult {}

        /// @param arrival orders the unclaimed results, oldest first
        record Unclaimed(
                GameLaunchResult result,
                long arrival
        ) implements PendingResult {}
    }

    /// What preparing the launch request of a match came to.
    sealed interface LaunchRequest {

        record Ready(ServiceGameRequest request) implements LaunchRequest {}

        /// None of the queue's map pools covers the rating of the game.
        record NoMapPool(double rating) implements LaunchRequest {}

        /// The map pool has no map that can be chosen.
        record NoMap(int mapPoolId) implements LaunchRequest {}

        /// The players have no session the game could be launched in.
        record NotConnected(Set<Integer> playerIds) implements LaunchRequest {

            public NotConnected {
                playerIds = Set.copyOf(playerIds);
            }
        }
    }

    /// Launches the game of a match the queue's matchmaker found, and waits until the game service reports whether
    /// every player joined it, or the wait times out. Meant for a virtual thread, as it blocks for up to
    /// [MatchmakerProperties.Launch#requestTimeout] plus [MatchmakerProperties.Launch#resultTimeout].
    LaunchOutcome launch(Match match, QueueInfo queueInfo) {
        Launch launch = new Launch(queueInfo, match);
        LOG.debug("Starting {} game between {} and {}", queueInfo.name(), playerIdsOf(match.teamA()),
                  playerIdsOf(match.teamB()));
        LaunchRequest launchRequest;
        try {
            launchRequest = createLaunchRequest(launch);
        } catch (RuntimeException e) {
            // For example, the database can't be reached
            LOG.error("Ladder game failed to start", e);
            return fail(launch, Outcome.ERRORED, null, Set.of());
        }

        switch (launchRequest) {
            case LaunchRequest.Ready(ServiceGameRequest request) -> sendLaunchRequest(launch, request);
            case LaunchRequest.NoMapPool(double rating) -> {
                LOG.error("Ladder game failed to start! No map pool available for rating {}", rating);
                return fail(launch, Outcome.ERRORED, null, Set.of());
            }
            case LaunchRequest.NoMap(int mapPoolId) -> {
                LOG.error("Ladder game failed to start! Map pool {} has no map that can be chosen", mapPoolId);
                return fail(launch, Outcome.ERRORED, null, Set.of());
            }
            case LaunchRequest.NotConnected(Set<Integer> notConnected) -> {
                LOG.info("Ladder game failed to start! Players {} are not connected", notConnected);
                return fail(launch, Outcome.TIMED_OUT, null, notConnected);
            }
        }

        // The timeouts complete it at the latest
        LaunchOutcome outcome = launch.outcome.join();
        if (outcome instanceof LaunchOutcome.Launched(int gameId)) {
            recordGame(queueInfo, gameId);
        }
        return outcome;
    }

    /// The game service writes the game before it reports the launch, so the game this refers to exists.
    private void recordGame(QueueInfo queueInfo, int gameId) {
        try {
            matchLauncherRepository.insertMatchmakerQueueGame(new MatchmakerQueueGameEntity(queueInfo.id(), gameId));
        } catch (RuntimeException e) {
            LOG.error("Unable to record game {} as a {} game", gameId, queueInfo.name(), e);
        }
    }

    private void sendLaunchRequest(Launch launch, ServiceGameRequest request) {
        launchesAwaitingResponse.put(launch.requestId, launch);
        launch.timeout = scheduler.schedule(() -> onResponseTimeout(launch.requestId),
                                            properties.launch().requestTimeout().toMillis(), TimeUnit.MILLISECONDS);
        gameLaunchEmitter.send(request).whenComplete((_, failure) -> {
            if (failure != null && launchesAwaitingResponse.remove(launch.requestId, launch)) {
                launch.cancelTimeout();
                LOG.warn("Ladder game failed to start! Unable to send the launch request", failure);
                fail(launch, Outcome.ERRORED, null, Set.of());
            }
        });
    }

    private LaunchRequest createLaunchRequest(Launch launch) {
        QueueInfo queueInfo = launch.queueInfo;
        Match match = launch.match;
        Map<Party.Player, SearchRating> ratings = new HashMap<>();
        match.searches().forEach(search -> ratings.putAll(search.playerRatings()));
        Comparator<Party.Player> byDisplayedRating = Comparator.comparingDouble(
                player -> Objects.requireNonNull(ratings.get(player)).displayedRating());

        double mapPoolRating = mapSelector.mapPoolRating(ratings.values());
        List<QueueMapPool> mapPools = matchLauncherRepository.loadMapPools(queueInfo.id());
        QueueMapPool mapPool = MapSelector.mapPoolFor(mapPools, mapPoolRating).orElse(null);
        if (mapPool == null) {
            return new LaunchRequest.NoMapPool(mapPoolRating);
        }
        String mapName = mapSelector.chooseMap(mapPool, playedMapVersionIds(launch)).orElse(null);
        if (mapName == null) {
            return new LaunchRequest.NoMap(mapPool.mapPoolId());
        }
        LOG.debug("Chose map {} from map pool {}", mapName, mapPool.mapPoolId());

        List<Party.Player> teamA = playersOf(match.teamA());
        List<Party.Player> teamB = playersOf(match.teamB());
        String title = gameName(List.of(teamA, teamB));
        int hostId = teamA.getFirst().getId();

        List<ServiceGameRequest.LaunchParameters> launchParameters = new ArrayList<>();
        Set<Integer> notConnected = new HashSet<>();
        List<Party.Player> slots = slotOrder(teamA.stream().sorted(byDisplayedRating).toList(),
                                             teamB.stream().sorted(byDisplayedRating).toList());
        for (int i = 0; i < slots.size(); i++) {
            Party.Player player = slots.get(i);
            Long sessionId = player.getPrimarySessionId();
            if (sessionId == null) {
                notConnected.add(player.getId());
                continue;
            }
            // FA uses Lua arrays, which start at 1, and teams 2 and 3; team 1 means no team
            launchParameters.add(new ServiceGameRequest.LaunchParameters(sessionId, player.getId(), i + 1, i % 2 + 2,
                                                                         chooseFaction(player)));
        }
        if (!notConnected.isEmpty()) {
            return new LaunchRequest.NotConnected(notConnected);
        }

        return new LaunchRequest.Ready(new ServiceGameRequest(launch.requestId, title, mapName, gameOptions(queueInfo),
                                                              queueInfo.leaderboard().id(),
                                                              queueInfo.featuredMod().id(), hostId, launchParameters));
    }

    private List<Integer> playedMapVersionIds(Launch launch) {
        Limit limit = Limit.of(properties.maps().antiRepetitionLimit());
        Instant since = instantSource.instant().minus(ANTI_REPETITION_PERIOD);
        return launch.playerIds()
                     .stream()
                     .flatMap(playerId -> matchLauncherRepository.loadPlayedMapVersionIds(playerId,
                                                                                          launch.queueInfo.id(), since,
                                                                                          limit).stream())
                     .filter(Objects::nonNull)
                     .toList();
    }

    /// Orders the players into map positions: the teams alternate, so each player's direct opponent is the one of
    /// the same rank in the other team, and the pairs of direct opponents are shuffled.
    ///
    /// @param teamA sorted by displayed rating
    /// @param teamB sorted by displayed rating
    static List<Party.Player> slotOrder(List<Party.Player> teamA, List<Party.Player> teamB) {
        if (teamA.size() != teamB.size()) {
            throw new IllegalArgumentException("Teams of %d and %d players".formatted(teamA.size(), teamB.size()));
        }

        List<List<Party.Player>> opponents = new ArrayList<>();
        for (int i = 0; i < teamA.size(); i++) {
            opponents.add(List.of(teamA.get(i), teamB.get(i)));
        }
        Collections.shuffle(opponents, ThreadLocalRandom.current());
        return opponents.stream().flatMap(List::stream).toList();
    }

    /// One of the factions the player chose for their party, or of the playable factions if they chose none of
    /// those.
    private static Faction chooseFaction(Party.Player player) {
        List<Faction> factions = player.getFactions().stream().filter(PLAYABLE_FACTIONS::contains).toList();
        List<Faction> choices = factions.isEmpty() ? List.copyOf(PLAYABLE_FACTIONS) : factions;
        return choices.get(ThreadLocalRandom.current().nextInt(choices.size()));
    }

    /// The game options of the queue's parameters, for example `{"GameOptions": {"Share": "ShareUntilDeath"}}`.
    Map<String, String> gameOptions(QueueInfo queueInfo) {
        String params = queueInfo.params();
        if (params == null) {
            return Map.of();
        }

        try {
            return jsonMapper.readValue(params, QueueParams.class).gameOptions();
        } catch (JacksonException e) {
            LOG.warn("Ignoring the game options of queue {}, unable to read its parameters '{}'", queueInfo.name(),
                     params, e);
            return Map.of();
        }
    }

    /// The name of a game of these teams, for example `Alice Vs Bob` or `Team CLAN Vs Team Carol`.
    static String gameName(List<List<Party.Player>> teams) {
        return teams.stream().map(MatchLauncher::teamName).collect(Collectors.joining(" Vs "));
    }

    /// The first player's name, or for a team the clan tag if all its players are in the same clan.
    private static String teamName(List<Party.Player> team) {
        String firstPlayerName = team.getFirst().getName();
        if (team.size() == 1) {
            return firstPlayerName;
        }

        Set<@Nullable String> clanTags = new HashSet<>();
        team.forEach(player -> clanTags.add(player.getClanTag()));
        String sharedClanTag = clanTags.size() == 1 ? clanTags.iterator().next() : null;
        return "Team " + (sharedClanTag == null || sharedClanTag.isEmpty() ? firstPlayerName : sharedClanTag);
    }

    @Incoming("game-launch-response")
    @RunOnVirtualThread
    void handleLaunchResponse(ServiceGameResponse response) {
        Launch launch = launchesAwaitingResponse.remove(response.requestId());
        if (launch == null) {
            LOG.debug("Dropping launch response nobody is waiting for: {}", response);
            return;
        }
        launch.cancelTimeout();

        switch (response.state()) {
            case ServiceGameResponse.State.Accepted(int gameId) -> awaitResult(launch, gameId);
            case ServiceGameResponse.State.Rejected() -> {
                LOG.warn("Ladder game failed to start! Game service rejected the launch for {}", launch.playerIds());
                fail(launch, Outcome.ERRORED, null, Set.of());
            }
        }
    }

    private void awaitResult(Launch launch, int gameId) {
        switch (pendingResults.computeIfAbsent(gameId, _ -> new PendingResult.Awaited(launch))) {
            case PendingResult.Awaited awaited when awaited.launch() == launch ->
                // A timeout that fires after the result claimed the launch finds nothing to remove
                    launch.timeout = scheduler.schedule(() -> onResultTimeout(gameId, awaited),
                                                        properties.launch().resultTimeout().toMillis(),
                                                        TimeUnit.MILLISECONDS);
            case PendingResult.Unclaimed unclaimed -> {
                if (pendingResults.remove(gameId, unclaimed)) {
                    unclaimedResultCount.decrementAndGet();
                    handleResult(launch, unclaimed.result());
                } else {
                    // Dropped as too old in the meantime, so wait for the result like for any other
                    awaitResult(launch, gameId);
                }
            }
            case PendingResult.Awaited _ -> {
                LOG.error("Game {} was accepted for two launches", gameId);
                fail(launch, Outcome.ERRORED, gameId, Set.of());
            }
        }
    }

    @Incoming("game-launch")
    @RunOnVirtualThread
    void handleLaunchResult(GameLaunchResult result) {
        int gameId = result.gameId();
        switch (pendingResults.computeIfAbsent(gameId, _ -> new PendingResult.Unclaimed(result,
                                                                                        resultArrivals.getAndIncrement()))) {
            case PendingResult.Unclaimed unclaimed when unclaimed.result() == result -> {
                unclaimedResultCount.incrementAndGet();
                dropOldestUnclaimedResults();
            }
            case PendingResult.Awaited awaited when pendingResults.remove(gameId, awaited) -> {
                awaited.launch().cancelTimeout();
                handleResult(awaited.launch(), result);
            }
            case PendingResult pending ->
                    LOG.debug("Dropping repeated launch result {}, game is already {}", result, pending);
        }
    }

    /// Drops the oldest unclaimed results once there are too many, as most results are of games other services or
    /// players launched.
    private void dropOldestUnclaimedResults() {
        while (unclaimedResultCount.get() > MAX_UNCLAIMED_LAUNCH_RESULTS) {
            Map.Entry<Integer, PendingResult.Unclaimed> oldest = null;
            for (Map.Entry<Integer, PendingResult> entry : pendingResults.entrySet()) {
                if (entry.getValue() instanceof PendingResult.Unclaimed unclaimed &&
                    (oldest == null || unclaimed.arrival() < oldest.getValue().arrival())) {
                    oldest = Map.entry(entry.getKey(), unclaimed);
                }
            }
            if (oldest == null) {
                return;
            }
            if (pendingResults.remove(oldest.getKey(), oldest.getValue())) {
                unclaimedResultCount.decrementAndGet();
            }
        }
    }

    private void handleResult(Launch launch, GameLaunchResult result) {
        switch (result) {
            case GameLaunchResult.Success(int gameId) -> succeed(launch, gameId);
            case GameLaunchResult.Failure(int gameId, Set<Integer> failedPlayerIds) -> {
                LOG.info("Ladder game {} failed to start! Players {} did not connect or closed their game", gameId,
                         failedPlayerIds);
                fail(launch, Outcome.TIMED_OUT, gameId, failedPlayerIds);
            }
        }
    }

    private void onResponseTimeout(String requestId) {
        Launch launch = launchesAwaitingResponse.remove(requestId);
        if (launch != null) {
            LOG.warn("Ladder game failed to start! No answer from the game service to launch request {}", requestId);
            fail(launch, Outcome.ERRORED, null, Set.of());
        }
    }

    private void onResultTimeout(int gameId, PendingResult.Awaited awaited) {
        if (pendingResults.remove(gameId, awaited)) {
            LOG.warn("Ladder game {} failed to start! No launch result from the game service", gameId);
            fail(awaited.launch(), Outcome.ERRORED, gameId, Set.of());
        }
    }

    private void succeed(Launch launch, int gameId) {
        if (launch.outcome.complete(new LaunchOutcome.Launched(gameId))) {
            LOG.debug("Ladder game {} launched successfully", gameId);
            count(launch, Outcome.SUCCESSFUL);
        }
    }

    /// @param abandoningPlayerIds the players whose fault the failure is
    /// @return the launch's outcome, which is only this failure if nothing decided the launch before
    private LaunchOutcome fail(Launch launch, Outcome outcome, @Nullable Integer gameId,
                               Set<Integer> abandoningPlayerIds) {
        if (launch.outcome.complete(new LaunchOutcome.Failed(gameId))) {
            count(launch, outcome);
            if (!abandoningPlayerIds.isEmpty()) {
                // The Python server registers matchmaker violations for them here
                LOG.info("Players failed to connect: {}", abandoningPlayerIds);
            }
        }
        return launch.outcome.join();
    }

    private void count(Launch launch, Outcome outcome) {
        Counter.builder("faf.matchmaker.matches")
               .tag("queue", launch.queueInfo.name())
               .tag("status", outcome.tag)
               .register(meterRegistry)
               .increment();
    }

    private static List<Party.Player> playersOf(Team team) {
        return team.searches().stream().flatMap(search -> search.playerRatings().keySet().stream()).toList();
    }

    private static List<Integer> playerIdsOf(Team team) {
        return playersOf(team).stream().map(Party.Player::getId).toList();
    }
}
