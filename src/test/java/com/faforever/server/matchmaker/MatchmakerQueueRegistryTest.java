package com.faforever.server.matchmaker;

import com.faforever.server.matchmaker.dto.FeaturedMod;
import com.faforever.server.matchmaker.dto.Leaderboard;
import com.faforever.server.matchmaker.dto.QueueInfo;
import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.faforever.server.message.service.OutboundLobbyMessage;
import com.faforever.server.party.Party;
import com.faforever.server.party.event.PartyEvent;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MatchmakerQueueRegistryTest {

    private static final QueueInfo LADDER = queueInfo(1, "ladder1v1");
    private static final QueueInfo TMM = queueInfo(2, "tmm2v2");

    private final MatchmakerQueueFactory matchmakerQueueFactory = mock();
    private final MatchmakerQueueRegistryRepository repository = mock();
    private final Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> lobbyEmitter = mock();
    private final PlayerLocker playerLocker = mock();
    private final MatchmakerQueue ladderQueue = mock();
    private final MatchmakerQueue tmmQueue = mock();
    private final Party party = mock();

    private MatchmakerQueueRegistry registry;

    private static QueueInfo queueInfo(int id, String name) {
        return new QueueInfo(id, name, 1, new FeaturedMod(1, "faf"), new Leaderboard(1, "ladder_1v1", null), null);
    }

    private static CompletableFuture<PlayerLocker.LockResult> locked() {
        return CompletableFuture.completedFuture(new PlayerLocker.LockResult(Set.of(), Set.of()));
    }

    private static CompletableFuture<PlayerLocker.LockResult> refused(Integer... playerIds) {
        return CompletableFuture.completedFuture(new PlayerLocker.LockResult(Set.of(playerIds), Set.of()));
    }

    private static CompletableFuture<PlayerLocker.LockResult> unanswered(Integer... playerIds) {
        return CompletableFuture.completedFuture(new PlayerLocker.LockResult(Set.of(), Set.of(playerIds)));
    }

    @BeforeEach
    void setUp() {
        when(repository.loadActiveQueues()).thenReturn(List.of(LADDER, TMM));
        when(matchmakerQueueFactory.create(LADDER)).thenReturn(ladderQueue);
        when(matchmakerQueueFactory.create(TMM)).thenReturn(tmmQueue);
        when(party.getMemberIds()).thenReturn(Set.of(1, 2));
        when(playerLocker.acquire(anyCollection())).thenReturn(locked());

        registry = new MatchmakerQueueRegistry(matchmakerQueueFactory, repository, lobbyEmitter, playerLocker);
        registry.updateMatchmakerQueues();
    }

    @Test
    void testPlayersLockedBeforeJoining() {
        registry.addPartyToQueue(party, LADDER.name());

        InOrder inOrder = inOrder(playerLocker, ladderQueue);
        inOrder.verify(playerLocker).acquire(Set.of(1, 2));
        inOrder.verify(ladderQueue).addParty(party);
    }

    @Test
    void testPartyNotJoiningWhenPlayersNotLocked() {
        when(playerLocker.acquire(anyCollection())).thenReturn(refused(2));

        registry.addPartyToQueue(party, LADDER.name());

        verify(ladderQueue, never()).addParty(any());
        verify(playerLocker).release(Set.of(1));
        MatchmakerMessage.SearchInfo stopped = new MatchmakerMessage.SearchInfo(LADDER.name(), MatchmakerState.STOP);
        verify(lobbyEmitter).send(OutboundLobbyMessage.forPlayer(1, stopped));
        verify(lobbyEmitter).send(OutboundLobbyMessage.forPlayer(2, stopped));
    }

    @Test
    void testLockOfPlayerSearchingElsewhereKeptWhenNotJoining() {
        when(playerLocker.acquire(anyCollection())).thenReturn(refused(2));
        when(tmmQueue.isSearching(1)).thenReturn(true);

        registry.addPartyToQueue(party, LADDER.name());

        verify(playerLocker, never()).release(anyCollection());
    }

    @Test
    void testLaunchingPartyNotLocked() {
        when(tmmQueue.isLaunching(party)).thenReturn(true);

        registry.addPartyToQueue(party, LADDER.name());

        verify(playerLocker, never()).acquire(anyCollection());
        verify(ladderQueue, never()).addParty(any());
    }

    @Test
    void testLeavingLastQueueReleasesLocks() {
        registry.removePartyFromQueue(party, LADDER.name());

        verify(ladderQueue).removeParty(party);
        verify(playerLocker).release(Set.of(1, 2));
    }

    @Test
    void testLeavingQueueKeepsLocksOfPlayersSearchingElsewhere() {
        when(tmmQueue.isSearching(2)).thenReturn(true);

        registry.removePartyFromQueue(party, LADDER.name());

        verify(playerLocker).release(Set.of(1));
    }

    @Test
    void testRemovedMemberReleased() {
        when(party.getMemberIds()).thenReturn(Set.of(1));

        registry.onPartyEvent(new PartyEvent.RemoveMember(party, 2));

        verify(ladderQueue).removeParty(party);
        verify(tmmQueue).removeParty(party);
        verify(playerLocker).release(Set.of(1, 2));
    }

    @Test
    void testUnansweredPlayerNotJoining() {
        when(playerLocker.acquire(anyCollection())).thenReturn(unanswered(1));

        registry.addPartyToQueue(party, LADDER.name());

        verify(ladderQueue, never()).addParty(any());
    }

    @Test
    void testRenewalExtendsLocksOfSearchingPlayers() {
        when(ladderQueue.searchingPlayerIds()).thenReturn(Set.of(1, 2));
        when(tmmQueue.searchingPlayerIds()).thenReturn(Set.of(3));
        when(ladderQueue.isSearching(anyInt())).thenReturn(true);
        when(tmmQueue.isSearching(3)).thenReturn(true);

        registry.renewPlayerLocks();

        verify(playerLocker).acquire(Set.of(1, 2, 3));
        verify(ladderQueue, never()).removeParty(any());
        verify(playerLocker, never()).release(anyCollection());
    }

    @Test
    void testRenewalWithoutSearchingPlayersDoesNothing() {
        registry.renewPlayerLocks();

        verify(playerLocker, never()).acquire(anyCollection());
    }

    @Test
    void testRefusedRenewalCancelsSearchInAllQueues() {
        when(ladderQueue.searchingPlayerIds()).thenReturn(Set.of(1, 2, 3));
        when(ladderQueue.partiesWith(Set.of(2))).thenReturn(Set.of(party));
        when(tmmQueue.partiesWith(Set.of(2))).thenReturn(Set.of());
        when(ladderQueue.isSearching(3)).thenReturn(true);
        when(playerLocker.acquire(anyCollection())).thenReturn(refused(2));

        registry.renewPlayerLocks();

        verify(ladderQueue).removeParty(party);
        verify(tmmQueue).removeParty(party);
        verify(playerLocker).release(Set.of(1, 2));
    }

    @Test
    void testUnansweredRenewalKeepsSearching() {
        when(ladderQueue.searchingPlayerIds()).thenReturn(Set.of(1, 2));
        when(ladderQueue.isSearching(anyInt())).thenReturn(true);
        when(playerLocker.acquire(anyCollection())).thenReturn(unanswered(2));

        registry.renewPlayerLocks();

        verify(ladderQueue, never()).removeParty(any());
        verify(playerLocker, never()).release(anyCollection());
    }
}
