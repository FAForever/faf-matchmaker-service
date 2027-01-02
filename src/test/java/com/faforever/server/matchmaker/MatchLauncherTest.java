package com.faforever.server.matchmaker;

import com.faforever.server.domain.MatchmakerQueueGameEntity;
import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.matchmaker.MatchLauncher.LaunchOutcome;
import com.faforever.server.matchmaker.algorithm.Match;
import com.faforever.server.matchmaker.algorithm.Search;
import com.faforever.server.matchmaker.algorithm.Team;
import com.faforever.server.matchmaker.dto.FeaturedMod;
import com.faforever.server.matchmaker.dto.Leaderboard;
import com.faforever.server.matchmaker.dto.MapPoolMap;
import com.faforever.server.matchmaker.dto.QueueInfo;
import com.faforever.server.matchmaker.dto.QueueMapPool;
import com.faforever.server.matchmaker.dto.SearchRating;
import com.faforever.server.message.client.Faction;
import com.faforever.server.message.service.GameLaunchResult;
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.message.service.ServiceGameResponse;
import com.faforever.server.party.Party;
import com.faforever.server.testutil.ManualInstantSource;
import com.faforever.server.testutil.ManualScheduledExecutorService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class MatchLauncherTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final int QUEUE_ID = 7;
    private static final int GAME_ID = 100;
    private static final String MAP_NAME = "scmp_007";
    private static final QueueInfo QUEUE_INFO = new QueueInfo(QUEUE_ID, "ladder1v1", 1, new FeaturedMod(3, "ladder1v1"),
                                                              new Leaderboard(2, "ladder_1v1", null),
                                                              """
                                                              {"GameOptions": {"Share": "ShareUntilDeath", "UnitCap": 1000}}""");
    private static final QueueMapPool MAP_POOL = new QueueMapPool(1, null, null, List.of(
            new MapPoolMap.Uploaded(11, 1, 21, MAP_NAME)));
    /// Generous, as it only bounds how long a broken test waits
    private static final long WAIT_MILLIS = 5000;

    @Inject
    MatchLauncher matchLauncher;
    @Inject
    @GameServiceTimeoutScheduler
    ManualScheduledExecutorService scheduler;
    @Inject
    MeterRegistry meterRegistry;

    @InjectMock
    MatchLauncherRepository matchLauncherRepository;
    @InjectMock
    MapSelector mapSelector;
    @InjectMock
    Emitter<ServiceGameRequest> gameLaunchEmitter;

    /// Runs the launches that wait for the game service, which the tests play
    private final ExecutorService launchExecutor = Executors.newVirtualThreadPerTaskExecutor();

    @BeforeEach
    void setUp() {
        when(mapSelector.mapPoolRating(any())).thenReturn(1000.0);
        when(mapSelector.chooseMap(any(), any())).thenReturn(Optional.of(MAP_NAME));
        when(matchLauncherRepository.loadMapPools(QUEUE_ID)).thenReturn(List.of(MAP_POOL));
        when(matchLauncherRepository.loadPlayedMapVersionIds(anyInt(), anyInt(), any(), any())).thenReturn(List.of());
        when(gameLaunchEmitter.send(any(ServiceGameRequest.class))).thenReturn(CompletableFuture.completedFuture(null));
    }

    /// Times out the launches the test left waiting, so their threads end.
    @AfterEach
    void finishLaunches() {
        scheduler.advance(Duration.ofMinutes(10));
        launchExecutor.close();
    }

    private Party.Player player(int id, @Nullable String clanTag) {
        Party.Player player = mock(Party.Player.class);
        when(player.getId()).thenReturn(id);
        when(player.getPrimarySessionId()).thenReturn(1000L + id);
        when(player.getFactions()).thenReturn(Set.of(Faction.CYBRAN));
        when(player.getName()).thenReturn("player" + id);
        when(player.getClanTag()).thenReturn(clanTag);
        return player;
    }

    private static Search search(Party.Player player, double displayedRating) {
        int playerId = player.getId();
        Party party = mock(Party.class);
        when(party.getMemberIds()).thenReturn(Set.of(playerId));
        when(party.getPlayers()).thenReturn(Set.of(player));
        return new Search(party, Map.of(player, new SearchRating(100, displayedRating + 300, 100)), 0);
    }

    private static Match match(List<Search> teamA, List<Search> teamB) {
        return new Match(new Team(teamA), new Team(teamB));
    }

    private Match oneVsOne() {
        return match(List.of(search(player(1, null), 1000)), List.of(search(player(2, null), 1100)));
    }

    private CompletableFuture<LaunchOutcome> launchInBackground(Match match) {
        return CompletableFuture.supplyAsync(() -> matchLauncher.launch(match, QUEUE_INFO), launchExecutor);
    }

    /// The launch request, once the launch in the background sent it.
    private ServiceGameRequest awaitRequest() {
        ArgumentCaptor<ServiceGameRequest> captor = ArgumentCaptor.forClass(ServiceGameRequest.class);
        verify(gameLaunchEmitter, timeout(WAIT_MILLIS)).send(captor.capture());
        return captor.getValue();
    }

    private static LaunchOutcome outcome(CompletableFuture<LaunchOutcome> launch)
            throws ExecutionException, InterruptedException, TimeoutException {
        return launch.get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
    }

    private double matches(String status) {
        return meterRegistry.get("faf.matchmaker.matches").tag("status", status).counter().count();
    }

    @Test
    void testLaunchRequestsGame() {
        launchInBackground(oneVsOne());

        ServiceGameRequest request = awaitRequest();
        assertEquals("player1 Vs player2", request.gameTitle());
        assertEquals(MAP_NAME, request.mapName());
        assertEquals(Map.of("Share", "ShareUntilDeath", "UnitCap", "1000"), request.gameOptions());
        assertEquals(2, request.leaderboardId());
        assertEquals(3, request.featuredModId());
        assertEquals(1, request.hostId());
        assertThat(request.playerLaunchParameters(), contains(
                new ServiceGameRequest.LaunchParameters(1001, 1, 1, 2, Faction.CYBRAN),
                new ServiceGameRequest.LaunchParameters(1002, 2, 2, 3, Faction.CYBRAN)));
    }

    @Test
    void testMapChosenFromPoolForRatingWithPlayedMaps() {
        QueueMapPool highRatedPool = new QueueMapPool(2, 1500, null, List.of(
                new MapPoolMap.Uploaded(12, 1, 22, "high")));
        when(matchLauncherRepository.loadMapPools(QUEUE_ID)).thenReturn(List.of(highRatedPool, MAP_POOL));
        when(matchLauncherRepository.loadPlayedMapVersionIds(eq(1), eq(QUEUE_ID), eq(NOW.minus(Duration.ofDays(1))),
                                                             any())).thenReturn(List.of(21));
        when(matchLauncherRepository.loadPlayedMapVersionIds(eq(2), eq(QUEUE_ID), any(), any())).thenReturn(
                Arrays.asList(null, 22));

        launchInBackground(oneVsOne());
        awaitRequest();

        verify(mapSelector).chooseMap(eq(MAP_POOL), argThatContainsExactly(21, 22));
    }

    /// The players' played maps are collected in no particular player order.
    private static List<Integer> argThatContainsExactly(Integer... mapVersionIds) {
        return argThat(
                played -> played.size() == mapVersionIds.length && new HashSet<>(played).equals(Set.of(mapVersionIds)));
    }

    @Test
    void testDirectOpponentsHaveTheSameRank() {
        Party.Player strongA = player(1, "CLAN");
        Party.Player weakA = player(2, "CLAN");
        Party.Player strongB = player(3, "ONE");
        Party.Player weakB = player(4, "TWO");
        Match match = match(List.of(search(strongA, 1500), search(weakA, 500)),
                            List.of(search(weakB, 600), search(strongB, 1400)));

        launchInBackground(match);

        ServiceGameRequest request = awaitRequest();
        assertEquals("Team CLAN Vs Team player4", request.gameTitle());
        assertEquals(1, request.hostId());
        List<ServiceGameRequest.LaunchParameters> slots = List.copyOf(request.playerLaunchParameters());
        Set<Set<Integer>> directOpponents = new HashSet<>();
        for (int i = 0; i < slots.size(); i += 2) {
            assertEquals(i + 1, slots.get(i).mapPosition());
            assertEquals(2, slots.get(i).team());
            assertEquals(i + 2, slots.get(i + 1).mapPosition());
            assertEquals(3, slots.get(i + 1).team());
            directOpponents.add(Set.of(slots.get(i).playerId(), slots.get(i + 1).playerId()));
        }
        assertEquals(Set.of(Set.of(2, 4), Set.of(1, 3)), directOpponents);
    }

    @Test
    void testPlayerWithoutSessionFailsLaunch() {
        Party.Player disconnected = player(2, null);
        when(disconnected.getPrimarySessionId()).thenReturn(null);

        LaunchOutcome outcome = matchLauncher.launch(match(List.of(search(player(1, null), 1000)),
                                                           List.of(search(disconnected, 1000))), QUEUE_INFO);

        assertEquals(new LaunchOutcome.Failed(null), outcome);
        verify(gameLaunchEmitter, never()).send(any(ServiceGameRequest.class));
        assertEquals(1, matches("timed out"));
    }

    @Test
    void testNoMapPoolForRatingFailsLaunch() {
        when(matchLauncherRepository.loadMapPools(QUEUE_ID)).thenReturn(
                List.of(new QueueMapPool(1, 2000, null, MAP_POOL.maps())));

        assertEquals(new LaunchOutcome.Failed(null), matchLauncher.launch(oneVsOne(), QUEUE_INFO));
        verify(gameLaunchEmitter, never()).send(any(ServiceGameRequest.class));
        assertEquals(1, matches("errored"));
    }

    @Test
    void testNoMapFailsLaunch() {
        when(mapSelector.chooseMap(any(), any())).thenReturn(Optional.empty());

        assertEquals(new LaunchOutcome.Failed(null), matchLauncher.launch(oneVsOne(), QUEUE_INFO));
        verify(gameLaunchEmitter, never()).send(any(ServiceGameRequest.class));
        assertEquals(1, matches("errored"));
    }

    @Test
    void testDatabaseFailureFailsLaunch() {
        when(matchLauncherRepository.loadMapPools(QUEUE_ID)).thenThrow(new IllegalStateException("unreachable"));

        assertEquals(new LaunchOutcome.Failed(null), matchLauncher.launch(oneVsOne(), QUEUE_INFO));
        verify(gameLaunchEmitter, never()).send(any(ServiceGameRequest.class));
        assertEquals(1, matches("errored"));
    }

    @Test
    void testUnsentRequestFailsLaunch() {
        when(gameLaunchEmitter.send(any(ServiceGameRequest.class))).thenReturn(
                CompletableFuture.failedFuture(new IllegalStateException("nacked")));

        assertEquals(new LaunchOutcome.Failed(null), matchLauncher.launch(oneVsOne(), QUEUE_INFO));
        assertEquals(1, matches("errored"));
    }

    @Test
    void testLaunchesRunInParallel() throws Exception {
        CompletableFuture<LaunchOutcome> first = launchInBackground(oneVsOne());
        CompletableFuture<LaunchOutcome> second = launchInBackground(
                match(List.of(search(player(3, null), 1000)), List.of(search(player(4, null), 1000))));

        ArgumentCaptor<ServiceGameRequest> captor = ArgumentCaptor.forClass(ServiceGameRequest.class);
        verify(gameLaunchEmitter, timeout(WAIT_MILLIS).times(2)).send(captor.capture());
        List<ServiceGameRequest> requests = captor.getAllValues();
        for (int i = 0; i < requests.size(); i++) {
            matchLauncher.handleLaunchResponse(new ServiceGameResponse(
                    requests.get(i).requestId(), new ServiceGameResponse.State.Accepted(GAME_ID + i)));
            matchLauncher.handleLaunchResult(new GameLaunchResult.Success(GAME_ID + i));
        }

        Set<LaunchOutcome> outcomes = Set.of(outcome(first), outcome(second));
        assertEquals(Set.of(new LaunchOutcome.Launched(GAME_ID), new LaunchOutcome.Launched(GAME_ID + 1)), outcomes);
    }

    @Test
    void testClaimedResultsDoNotCountAgainstUnclaimedLimit() throws Exception {
        CompletableFuture<LaunchOutcome> first = launchInBackground(oneVsOne());
        CompletableFuture<LaunchOutcome> second = launchInBackground(
                match(List.of(search(player(3, null), 1000)), List.of(search(player(4, null), 1000))));
        ArgumentCaptor<ServiceGameRequest> captor = ArgumentCaptor.forClass(ServiceGameRequest.class);
        verify(gameLaunchEmitter, timeout(WAIT_MILLIS).times(2)).send(captor.capture());
        // The launches run in parallel, so their requests arrive in either order
        Map<Integer, String> requestIdsByHost = captor.getAllValues()
                                                      .stream()
                                                      .collect(Collectors.toMap(ServiceGameRequest::hostId,
                                                                                ServiceGameRequest::requestId));
        int secondGameId = GAME_ID + 1;

        matchLauncher.handleLaunchResult(new GameLaunchResult.Success(secondGameId));
        matchLauncher.handleLaunchResult(new GameLaunchResult.Success(GAME_ID));
        matchLauncher.handleLaunchResponse(new ServiceGameResponse(
                Objects.requireNonNull(requestIdsByHost.get(1)), new ServiceGameResponse.State.Accepted(GAME_ID)));
        // With the second game's, 256 unclaimed results: as many as are kept
        for (int otherGameId = GAME_ID + 10; otherGameId < GAME_ID + 10 + 255; otherGameId++) {
            matchLauncher.handleLaunchResult(new GameLaunchResult.Success(otherGameId));
        }
        matchLauncher.handleLaunchResponse(new ServiceGameResponse(
                Objects.requireNonNull(requestIdsByHost.get(3)), new ServiceGameResponse.State.Accepted(secondGameId)));

        assertEquals(new LaunchOutcome.Launched(GAME_ID), outcome(first));
        assertEquals(new LaunchOutcome.Launched(secondGameId), outcome(second));
    }

    @Nested
    class Launched {

        private CompletableFuture<LaunchOutcome> launch = new CompletableFuture<>();
        private String requestId = "";

        @BeforeEach
        void launch() {
            launch = launchInBackground(oneVsOne());
            requestId = awaitRequest().requestId();
        }

        private void accept() {
            matchLauncher.handleLaunchResponse(
                    new ServiceGameResponse(requestId, new ServiceGameResponse.State.Accepted(GAME_ID)));
        }

        @Test
        void testSuccessRecordsGame() throws Exception {
            accept();
            matchLauncher.handleLaunchResult(new GameLaunchResult.Success(GAME_ID));

            assertEquals(new LaunchOutcome.Launched(GAME_ID), outcome(launch));
            ArgumentCaptor<MatchmakerQueueGameEntity> captor = ArgumentCaptor.forClass(MatchmakerQueueGameEntity.class);
            verify(matchLauncherRepository).insertMatchmakerQueueGame(captor.capture());
            assertEquals(QUEUE_ID, captor.getValue().getId().matchmakerQueueId());
            assertEquals(GAME_ID, captor.getValue().getId().gameStatsId());
            assertEquals(1, matches("successful"));
        }

        @Test
        void testResultBeforeResponseIsKept() throws Exception {
            matchLauncher.handleLaunchResult(new GameLaunchResult.Success(GAME_ID));
            accept();

            assertEquals(new LaunchOutcome.Launched(GAME_ID), outcome(launch));
        }

        @Test
        void testOldestUnclaimedResultsDropped() throws Exception {
            sendResult(GAME_ID);
            for (int otherGameId = GAME_ID + 1; otherGameId <= GAME_ID + 256; otherGameId++) {
                sendResult(otherGameId);
            }
            accept();

            assertFalse(launch.isDone());
            scheduler.advance(Duration.ofMinutes(5));
            assertEquals(new LaunchOutcome.Failed(GAME_ID), outcome(launch));
        }

        private void sendResult(int gameId) {
            matchLauncher.handleLaunchResult(new GameLaunchResult.Success(gameId));
        }

        @Test
        void testFailedLaunch() throws Exception {
            accept();
            matchLauncher.handleLaunchResult(new GameLaunchResult.Failure(GAME_ID, Set.of(2)));

            assertEquals(new LaunchOutcome.Failed(GAME_ID), outcome(launch));
            verify(matchLauncherRepository, never()).insertMatchmakerQueueGame(any());
            assertEquals(1, matches("timed out"));
        }

        @Test
        void testRejectedLaunch() throws Exception {
            matchLauncher.handleLaunchResponse(
                    new ServiceGameResponse(requestId, new ServiceGameResponse.State.Rejected()));

            assertEquals(new LaunchOutcome.Failed(null), outcome(launch));
            assertEquals(1, matches("errored"));
        }

        @Test
        void testNoResponseFailsLaunch() throws Exception {
            scheduler.advance(Duration.ofSeconds(10));

            assertEquals(new LaunchOutcome.Failed(null), outcome(launch));
            assertEquals(1, matches("errored"));

            // A late answer changes nothing
            accept();
            matchLauncher.handleLaunchResult(new GameLaunchResult.Success(GAME_ID));
            verify(matchLauncherRepository, never()).insertMatchmakerQueueGame(any());
        }

        @Test
        void testNoResultFailsLaunch() throws Exception {
            accept();
            scheduler.advance(Duration.ofMinutes(5));

            assertEquals(new LaunchOutcome.Failed(GAME_ID), outcome(launch));
            assertEquals(1, matches("errored"));
        }

        @Test
        void testResponseCancelsResponseTimeout() {
            accept();
            scheduler.advance(Duration.ofSeconds(10));

            assertFalse(launch.isDone());
        }

        @Test
        void testUnknownResponseIsIgnored() {
            matchLauncher.handleLaunchResponse(
                    new ServiceGameResponse("other", new ServiceGameResponse.State.Rejected()));

            assertFalse(launch.isDone());
        }
    }

    @Test
    void testGameNameUsesSharedClanTagOnlyForTeams() {
        Party.Player soloClanMember = player(1, "CLAN");
        Party.Player clanless = player(2, null);
        Party.Player otherClanless = player(3, null);

        assertEquals("player1 Vs player2", MatchLauncher.gameName(List.of(List.of(soloClanMember), List.of(clanless))));
        assertEquals("Team player2 Vs Team player1", MatchLauncher.gameName(
                List.of(List.of(clanless, otherClanless), List.of(soloClanMember, clanless))));
    }

    @Test
    void testGameOptionsWithoutParams() {
        assertEquals(Map.of(), matchLauncher.gameOptions(queueInfo(null)));
        assertEquals(Map.of(), matchLauncher.gameOptions(queueInfo("{}")));
        assertEquals(Map.of(), matchLauncher.gameOptions(queueInfo("not json")));
    }

    @Test
    void testGameOptionsIgnoreOtherParams() {
        assertEquals(Map.of("Share", "ShareUntilDeath", "Victory", "true"), matchLauncher.gameOptions(queueInfo("""
                                                                                                                {"GameOptions": {"Share": "ShareUntilDeath", "Victory": true}, "other": 1}""")));
    }

    private static QueueInfo queueInfo(@Nullable String params) {
        return new QueueInfo(1, "queue", 1, QUEUE_INFO.featuredMod(), QUEUE_INFO.leaderboard(), params);
    }

    static class Producers {

        @Produces
        @Singleton
        ManualInstantSource instantSource() {
            return new ManualInstantSource(NOW);
        }

        @Produces
        @Singleton
        @GameServiceTimeoutScheduler
        ManualScheduledExecutorService scheduler(ManualInstantSource instantSource) {
            return new ManualScheduledExecutorService(instantSource);
        }

        @Produces
        @Singleton
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }
}
