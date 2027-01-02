package com.faforever.server.matchmaker;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.matchmaker.algorithm.Match;
import com.faforever.server.matchmaker.algorithm.Matchmaker;
import com.faforever.server.matchmaker.algorithm.MatchmakerResult;
import com.faforever.server.matchmaker.algorithm.MatchmakerSelector;
import com.faforever.server.matchmaker.algorithm.Search;
import com.faforever.server.matchmaker.algorithm.Team;
import com.faforever.server.matchmaker.dto.FeaturedMod;
import com.faforever.server.matchmaker.dto.Leaderboard;
import com.faforever.server.matchmaker.dto.QueueInfo;
import com.faforever.server.matchmaker.event.MatchFoundEvent;
import com.faforever.server.matchmaker.event.QueueUpdateEvent;
import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.service.OutboundLobbyMessage;
import com.faforever.server.party.Party;
import com.faforever.server.party.PartyMemberRegistry;
import com.faforever.server.testutil.CallerThreadExecutorService;
import com.faforever.server.testutil.HeldExecutorService;
import com.faforever.server.testutil.ManualInstantSource;
import com.faforever.server.testutil.ManualScheduledExecutorService;
import jakarta.enterprise.event.Event;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MatchmakerQueueTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Duration POP_INTERVAL = Duration.ofSeconds(30);
    private static final QueueInfo QUEUE_INFO = new QueueInfo(7, "ladder1v1", 1, new FeaturedMod(3, "ladder1v1"),
                                                              new Leaderboard(2, "ladder_1v1", null), null);
    private static final int GAME_ID = 100;

    private final ManualInstantSource instantSource = new ManualInstantSource(NOW);
    private final ManualScheduledExecutorService popScheduler = new ManualScheduledExecutorService(instantSource);
    private final Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> emitter = mock();
    private final Event<QueueUpdateEvent> queueUpdateEvent = mock();
    private final Event<MatchFoundEvent> matchFoundEvent = mock();
    private final Matchmaker matchmaker = mock();
    private final MatchLauncher matchLauncher = mock();
    private final PlayerLocker playerLocker = mock();
    private final PartyMemberRegistry partyMemberRegistry = mock();
    private final List<Collection<Search>> searchesPerPop = new ArrayList<>();

    private final MatchmakerSelector matchmakerSelector = mock();
    private final MatchmakerProperties properties = mock();

    private MatchmakerQueue queue;

    @BeforeEach
    void setUp() {
        when(matchmakerSelector.select(QUEUE_INFO)).thenReturn(matchmaker);
        when(properties.popInterval()).thenReturn(POP_INTERVAL);
        when(matchmaker.find(any(), anyInt(), anyInt())).thenAnswer(invocation -> {
            Collection<Search> searches = List.copyOf(invocation.getArgument(0));
            searchesPerPop.add(searches);
            return new MatchmakerResult(List.of(), List.copyOf(searches));
        });

        queue = createQueue(new CallerThreadExecutorService());
    }

    private MatchmakerQueue createQueue(ExecutorService potentialMatchExecutor) {
        MatchmakerQueue matchmakerQueue = new MatchmakerQueue(QUEUE_INFO, emitter, queueUpdateEvent, matchFoundEvent,
                                                              instantSource, matchmakerSelector, matchLauncher,
                                                              playerLocker, partyMemberRegistry,
                                                              potentialMatchExecutor,
                                                              new CallerThreadExecutorService(), popScheduler,
                                                              properties);
        matchmakerQueue.startPops();
        return matchmakerQueue;
    }

    private static Party party(int playerId) {
        Party.Player player = mock(Party.Player.class);
        when(player.getId()).thenReturn(playerId);
        Party party = mock(Party.class);
        when(party.getMemberIds()).thenReturn(Set.of(playerId));
        when(party.getPlayers()).thenReturn(Set.of(player));
        return party;
    }

    /// Matches the two searches of the next pop into a game.
    private void matchNextPop() {
        doAnswer(invocation -> {
            List<Search> searches = List.copyOf(invocation.<Collection<Search>>getArgument(0));
            Match match = new Match(new Team(List.of(searches.get(0))), new Team(List.of(searches.get(1))));
            return new MatchmakerResult(List.of(match), List.of());
        }).when(matchmaker).find(any(), anyInt(), anyInt());
    }

    private void verifySent(int playerId, MatchmakerMessage.Server message) {
        verify(emitter).send(OutboundLobbyMessage.forPlayer(playerId, message));
    }

    @Test
    void testFirstPopAfterInterval() {
        assertEquals(NOW.plus(POP_INTERVAL), queue.asMessage().popTime().toInstant());

        popScheduler.advance(POP_INTERVAL.minusMillis(1));
        verify(matchmaker, never()).find(any(), anyInt(), anyInt());

        popScheduler.advance(Duration.ofMillis(1));
        verify(matchmaker).find(any(), anyInt(), anyInt());
    }

    @Test
    void testNextPopScheduledAfterPop() {
        popScheduler.advance(POP_INTERVAL);

        assertEquals(NOW.plus(POP_INTERVAL.multipliedBy(2)), queue.asMessage().popTime().toInstant());
        popScheduler.advance(POP_INTERVAL);
        verify(matchmaker, times(2)).find(any(), anyInt(), anyInt());
    }

    @Test
    void testFailedPopStillSchedulesNext() {
        doThrow(new IllegalStateException("broken")).when(matchmaker).find(any(), anyInt(), anyInt());

        popScheduler.advance(POP_INTERVAL.multipliedBy(2));

        verify(matchmaker, times(2)).find(any(), anyInt(), anyInt());
    }

    @Test
    void testUnmatchedSearchesWaitLonger() {
        queue.addParty(party(1));

        popScheduler.advance(POP_INTERVAL.multipliedBy(2));

        assertEquals(0, searchesPerPop.get(0).iterator().next().failedMatchingAttempts());
        assertEquals(1, searchesPerPop.get(1).iterator().next().failedMatchingAttempts());
    }

    @Test
    void testClosedQueueStopsPopping() {
        queue.close();

        popScheduler.advance(POP_INTERVAL.multipliedBy(2));

        verify(matchmaker, never()).find(any(), anyInt(), anyInt());
    }

    @Test
    void testMatchedPartiesAreToldAndLaunched() {
        Party party = party(1);
        Party otherParty = party(2);
        queue.addParty(party);
        queue.addParty(otherParty);
        matchNextPop();
        when(matchLauncher.launch(any(), any())).thenReturn(new MatchLauncher.LaunchOutcome.Launched(GAME_ID));

        popScheduler.advance(POP_INTERVAL);

        MatchmakerMessage.MatchmakerMatchFoundResponse matchFound =
                new MatchmakerMessage.MatchmakerMatchFoundResponse("ladder1v1");
        verifySent(1, matchFound);
        verifySent(2, matchFound);
        verify(matchFoundEvent).fire(new MatchFoundEvent(QUEUE_INFO.asQueue(), Set.of(party, otherParty)));
        verify(matchLauncher).launch(any(), any());
        verify(playerLocker, never()).release(any());
        verify(emitter, never()).send(OutboundLobbyMessage.forPlayer(
                1, new MatchmakerMessage.MatchmakerMatchCancelledResponse(GAME_ID)));
        assertEquals(0, queue.asMessage().numberOfPlayers());
    }

    @Test
    void testFailedLaunchCancelsMatch() {
        queue.addParty(party(1));
        queue.addParty(party(2));
        matchNextPop();
        when(matchLauncher.launch(any(), any())).thenReturn(new MatchLauncher.LaunchOutcome.Failed(GAME_ID));

        popScheduler.advance(POP_INTERVAL);

        verifySent(1, new MatchmakerMessage.MatchmakerMatchCancelledResponse(GAME_ID));
        verifySent(2, new MatchmakerMessage.MatchmakerMatchCancelledResponse(GAME_ID));
        verify(playerLocker).release(Set.of(1, 2));
    }

    @Test
    void testCrashedLaunchCancelsMatch() {
        queue.addParty(party(1));
        queue.addParty(party(2));
        matchNextPop();
        when(matchLauncher.launch(any(), any())).thenThrow(new IllegalStateException("broken"));

        popScheduler.advance(POP_INTERVAL);

        verifySent(1, new MatchmakerMessage.MatchmakerMatchCancelledResponse(null));
        verify(playerLocker).release(Set.of(1, 2));
    }

    @Test
    void testSearchingPlayers() {
        Party party = party(1);
        queue.addParty(party);
        queue.addParty(party(2));

        assertTrue(queue.isSearching(1));
        assertFalse(queue.isSearching(3));
        assertEquals(Set.of(1, 2), queue.searchingPlayerIds());
        assertEquals(Set.of(party), queue.partiesWith(Set.of(1, 3)));
    }

    @Test
    void testPartiesLaunchingUntilLaunchEnds() {
        Party party = party(1);
        queue.addParty(party);
        queue.addParty(party(2));
        matchNextPop();
        AtomicBoolean launchingDuringLaunch = new AtomicBoolean();
        when(matchLauncher.launch(any(), any())).thenAnswer(_ -> {
            launchingDuringLaunch.set(queue.isLaunching(party));
            return new MatchLauncher.LaunchOutcome.Launched(GAME_ID);
        });

        popScheduler.advance(POP_INTERVAL);

        assertTrue(launchingDuringLaunch.get());
        assertFalse(queue.isLaunching(party));
    }

    /// Matches two searches into a game, and leaves a single search waiting.
    private void matchPairs() {
        doAnswer(invocation -> {
            List<Search> searches = List.copyOf(invocation.<Collection<Search>>getArgument(0));
            if (searches.size() < 2) {
                return new MatchmakerResult(List.of(), searches);
            }
            Match match = new Match(new Team(List.of(searches.get(0))), new Team(List.of(searches.get(1))));
            return new MatchmakerResult(List.of(match), searches.subList(2, searches.size()));
        }).when(matchmaker).find(any(), anyInt(), anyInt());
    }

    private static Party partyOfSize(int size) {
        Party party = party(100 + size);
        when(party.getSize()).thenReturn(size);
        return party;
    }

    @Test
    void testPartyOutsideQueueToldOfPotentialMatch() {
        Party waiting = party(1);
        Party outsider = party(2);
        when(waiting.getSize()).thenReturn(1);
        when(outsider.getSize()).thenReturn(1);
        queue.addParty(waiting);
        when(partyMemberRegistry.getParties()).thenReturn(Set.of(waiting, outsider));
        matchPairs();

        popScheduler.advance(POP_INTERVAL);

        verifySent(2, new MatchmakerMessage.PotentialMatchInfo(QUEUE_INFO.name(), true));
        verify(emitter, never()).send(OutboundLobbyMessage.forPlayer(
                1, new MatchmakerMessage.PotentialMatchInfo(QUEUE_INFO.name(), true)));
        // The pop and one simulation, for the outsider only
        verify(matchmaker, times(2)).find(any(), anyInt(), anyInt());
    }

    @Test
    void testPotentialMatchOnlySentWhenItChanges() {
        Party waiting = party(1);
        Party outsider = party(2);
        when(waiting.getSize()).thenReturn(1);
        when(outsider.getSize()).thenReturn(1);
        queue.addParty(waiting);
        when(partyMemberRegistry.getParties()).thenReturn(Set.of(waiting, outsider));
        matchPairs();

        popScheduler.advance(POP_INTERVAL.multipliedBy(2));
        verify(emitter, times(1)).send(OutboundLobbyMessage.forPlayer(
                2, new MatchmakerMessage.PotentialMatchInfo(QUEUE_INFO.name(), true)));

        queue.removeParty(waiting);
        popScheduler.advance(POP_INTERVAL);
        verifySent(2, new MatchmakerMessage.PotentialMatchInfo(QUEUE_INFO.name(), false));
    }

    @Test
    void testNoSimulationWithoutWaitingSearches() {
        Party outsider = partyOfSize(1);
        when(partyMemberRegistry.getParties()).thenReturn(Set.of(outsider));

        popScheduler.advance(POP_INTERVAL);

        assertEquals(Set.of(), queue.findPotentialMatches(List.of()).join());
        verify(matchmaker, times(1)).find(any(), anyInt(), anyInt());
    }

    @Test
    void testPartiesThatCantBeMatchedAreNotSimulated() {
        Party waiting = party(1);
        when(waiting.getSize()).thenReturn(1);
        queue.addParty(waiting);
        Party tooLarge = partyOfSize(2);
        Party empty = partyOfSize(0);
        when(partyMemberRegistry.getParties()).thenReturn(Set.of(waiting, tooLarge, empty));
        matchPairs();

        popScheduler.advance(POP_INTERVAL);

        // Only the pop: the waiting party is in the queue, the others can't play a 1v1
        verify(matchmaker, times(1)).find(any(), anyInt(), anyInt());
    }

    @Test
    void testFailedSimulationIsNoPotentialMatch() {
        Party waiting = party(1);
        Party outsider = party(2);
        when(waiting.getSize()).thenReturn(1);
        when(outsider.getSize()).thenReturn(1);
        queue.addParty(waiting);
        when(partyMemberRegistry.getParties()).thenReturn(Set.of(waiting, outsider));
        doAnswer(invocation -> {
            List<Search> searches = List.copyOf(invocation.<Collection<Search>>getArgument(0));
            if (searches.size() > 1) {
                throw new IllegalStateException("broken");
            }
            return new MatchmakerResult(List.of(), searches);
        }).when(matchmaker).find(any(), anyInt(), anyInt());

        popScheduler.advance(POP_INTERVAL);

        verify(emitter, never()).send(OutboundLobbyMessage.forPlayer(
                2, new MatchmakerMessage.PotentialMatchInfo(QUEUE_INFO.name(), true)));
    }

    @Test
    void testPopWhileSimulationsRunSkipsItsRound() {
        queue.close();
        HeldExecutorService potentialMatchExecutor = new HeldExecutorService();
        MatchmakerQueue heldQueue = createQueue(potentialMatchExecutor);
        Party waiting = party(1);
        Party outsider = party(2);
        when(waiting.getSize()).thenReturn(1);
        when(outsider.getSize()).thenReturn(1);
        heldQueue.addParty(waiting);
        when(partyMemberRegistry.getParties()).thenReturn(Set.of(waiting, outsider));
        matchPairs();

        popScheduler.advance(POP_INTERVAL.multipliedBy(2));
        assertEquals(1, potentialMatchExecutor.held());
        verify(emitter, never()).send(OutboundLobbyMessage.forPlayer(
                2, new MatchmakerMessage.PotentialMatchInfo(QUEUE_INFO.name(), true)));

        potentialMatchExecutor.runNext();
        verifySent(2, new MatchmakerMessage.PotentialMatchInfo(QUEUE_INFO.name(), true));
        popScheduler.advance(POP_INTERVAL);
        assertEquals(1, potentialMatchExecutor.held());
    }
}
