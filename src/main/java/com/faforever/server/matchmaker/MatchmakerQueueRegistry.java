package com.faforever.server.matchmaker;

import com.faforever.server.matchmaker.dto.Queue;
import com.faforever.server.matchmaker.dto.QueueInfo;
import com.faforever.server.matchmaker.event.MatchFoundEvent;
import com.faforever.server.matchmaker.event.QueueUpdateEvent;
import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.dto.MatchmakerQueueInfo;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.faforever.server.message.service.OutboundLobbyMessage;
import com.faforever.server.party.Party;
import com.faforever.server.party.event.PartyEvent;
import io.micrometer.core.annotation.Timed;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@ApplicationScoped
class MatchmakerQueueRegistry {

    private final MatchmakerQueueFactory matchmakerQueueFactory;

    private final MatchmakerQueueRegistryRepository matchmakerQueueRegistryRepository;

    private final Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> lobbyEmitter;

    private final PlayerLocker playerLocker;

    private final Map<String, MatchmakerQueue> matchmakerQueues = new ConcurrentHashMap<>();
    private final Map<Queue, MatchmakerQueueInfo> dirtyQueues = new ConcurrentHashMap<>();

    public MatchmakerQueueRegistry(MatchmakerQueueFactory matchmakerQueueFactory,
                                   MatchmakerQueueRegistryRepository matchmakerQueueRegistryRepository, @Channel(
                    "lobby-outbound") Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> lobbyEmitter,
                                   PlayerLocker playerLocker) {
        this.matchmakerQueueFactory = matchmakerQueueFactory;
        this.matchmakerQueueRegistryRepository = matchmakerQueueRegistryRepository;
        this.lobbyEmitter = lobbyEmitter;
        this.playerLocker = playerLocker;
    }

    @Scheduled(every = "1s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Timed(value = "faf.matchmaker.queue.update", histogram = true)
    @RunOnVirtualThread
    void sendMatchmakerQueueUpdates() {
        Map<Queue, MatchmakerQueueInfo> frozenDirtyQueues = Map.copyOf(dirtyQueues);
        if (frozenDirtyQueues.isEmpty()) {
            return;
        }

        lobbyEmitter.send(OutboundLobbyMessage.forAll(
                new MatchmakerMessage.MatchmakerInfo(null, Set.copyOf(frozenDirtyQueues.values()))));

        frozenDirtyQueues.forEach(dirtyQueues::remove);
    }

    @Scheduled(every = "${faf.matchmaker-queue.refresh-period}",
               skipExecutionIf = Scheduled.ApplicationNotRunning.class)
    @Timed("faf.matchmaker.queue.refresh")
    @RunOnVirtualThread
    void updateMatchmakerQueues() {
        Set<QueueInfo> queueInfos = Set.copyOf(matchmakerQueueRegistryRepository.loadActiveQueues());

        queueInfos.forEach(queueInfo -> matchmakerQueues.compute(queueInfo.name(), (_, existingQueue) -> {
            if (existingQueue == null) {
                return matchmakerQueueFactory.create(queueInfo);
            }

            if (!existingQueue.matches(queueInfo)) {
                matchmakerQueueFactory.destroy(existingQueue);
                return matchmakerQueueFactory.create(queueInfo);
            }

            return existingQueue;
        }));

        Set<String> staleQueueNames = new HashSet<>(matchmakerQueues.keySet());
        queueInfos.stream().map(QueueInfo::name).forEach(staleQueueNames::remove);
        staleQueueNames.forEach(queueName -> {
            MatchmakerQueue removed = matchmakerQueues.remove(queueName);
            if (removed != null) {
                matchmakerQueueFactory.destroy(removed);
            }
        });

        matchmakerQueues.values().forEach(MatchmakerQueue::sendUpdate);
    }

    /// Extends the locks of the searching players before they expire. A player whose lock the game service refuses to
    /// extend let it expire and joined another game meanwhile, so their party stops searching. A renewal the game
    /// service doesn't answer is tried again next time, as the lock outlasts a few missed renewals.
    @Scheduled(every = "${faf.matchmaker.lock-renewal-interval}",
               skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Timed("faf.matchmaker.lock.renew")
    @RunOnVirtualThread
    void renewPlayerLocks() {
        Set<Integer> searchingPlayerIds = matchmakerQueues.values()
                                                          .stream()
                                                          .flatMap(queue -> queue.searchingPlayerIds().stream())
                                                          .collect(Collectors.toSet());
        if (searchingPlayerIds.isEmpty()) {
            return;
        }

        PlayerLocker.LockResult result = playerLocker.acquire(searchingPlayerIds).join();
        if (!result.unanswered().isEmpty()) {
            LOG.warn("Unable to renew the matchmaker locks of players {}", result.unanswered());
        }
        if (!result.refused().isEmpty()) {
            LOG.info("Game service refused to renew the matchmaker locks of players {}, cancelling their searches",
                     result.refused());
            cancelSearchesOf(result.refused());
        }
        // A party that stopped searching while the renewal was sent may have been locked again after its release
        releaseIdlePlayers(searchingPlayerIds);
    }

    private void cancelSearchesOf(Set<Integer> playerIds) {
        Set<Party> parties = matchmakerQueues.values()
                                             .stream()
                                             .flatMap(queue -> queue.partiesWith(playerIds).stream())
                                             .collect(Collectors.toSet());
        parties.forEach(party -> matchmakerQueues.values().forEach(queue -> queue.removeParty(party)));
    }

    void onPartyEvent(@Observes PartyEvent partyEvent) {
        Party party = partyEvent.party();
        Set<Integer> playerIds = new HashSet<>(party.getMemberIds());
        switch (partyEvent) {
            case PartyEvent.RemoveMember(_, int playerId) -> playerIds.add(playerId);
            case PartyEvent.AddMember _, PartyEvent.Disband _ -> {}
        }
        matchmakerQueues.values().forEach(matchmakerQueue -> matchmakerQueue.removeParty(party));
        releaseIdlePlayers(playerIds);
    }

    /// A matched party stops searching in the other queues.
    void onMatchFound(@Observes MatchFoundEvent matchFoundEvent) {
        matchmakerQueues.forEach((queueName, matchmakerQueue) -> {
            if (!queueName.equals(matchFoundEvent.queue().technicalName())) {
                matchFoundEvent.parties().forEach(matchmakerQueue::removeParty);
            }
        });
    }

    void addPartyToQueue(Party party, String queueName) {
        MatchmakerQueue matchmakerQueue = matchmakerQueues.get(queueName);
        if (matchmakerQueue == null) {
            LOG.warn("Matchmaker queue {} no longer exists", queueName);
            return;
        }

        if (matchmakerQueues.values().stream().anyMatch(queue -> queue.isLaunching(party))) {
            LOG.warn("Party can't join queue {} while its match is launching", queueName);
            return;
        }

        // A party already searching in another queue extends the locks its players hold
        Set<Integer> playerIds = party.getMemberIds();
        Set<Integer> notLocked = playerLocker.acquire(playerIds).join().notLocked();
        if (!notLocked.isEmpty()) {
            LOG.info("Party can't join queue {}, unable to lock players {}", queueName, notLocked);
            Set<Integer> locked = new HashSet<>(playerIds);
            locked.removeAll(notLocked);
            releaseIdlePlayers(locked);
            MatchmakerMessage.SearchInfo searchInfo = new MatchmakerMessage.SearchInfo(queueName,
                                                                                       MatchmakerState.STOP);
            playerIds.forEach(playerId -> lobbyEmitter.send(OutboundLobbyMessage.forPlayer(playerId, searchInfo)));
            return;
        }

        matchmakerQueue.addParty(party);
    }

    void removePartyFromQueue(Party party, String queueName) {
        MatchmakerQueue matchmakerQueue = matchmakerQueues.get(queueName);
        if (matchmakerQueue == null) {
            LOG.warn("Matchmaker queue {} no longer exists", queueName);
            return;
        }

        matchmakerQueue.removeParty(party);
        releaseIdlePlayers(party.getMemberIds());
    }

    /// Releases the locks of the players that neither search in a queue nor are in a match being launched, which
    /// consumes them.
    private void releaseIdlePlayers(Collection<Integer> playerIds) {
        Set<Integer> idlePlayerIds = playerIds.stream().filter(this::isIdle).collect(Collectors.toSet());
        if (!idlePlayerIds.isEmpty()) {
            playerLocker.release(idlePlayerIds);
        }
    }

    private boolean isIdle(int playerId) {
        return matchmakerQueues.values()
                               .stream()
                               .noneMatch(queue -> queue.isSearching(playerId) || queue.isLaunching(playerId));
    }

    void sendQueueInfo(String requestId, long sessionId) {
        Set<MatchmakerQueueInfo> matchmakerQueueInfos = matchmakerQueues.values()
                                                                        .stream()
                                                                        .map(MatchmakerQueue::asMessage)
                                                                        .collect(Collectors.toSet());
        MatchmakerMessage.MatchmakerInfo matchmakerInfo = new MatchmakerMessage.MatchmakerInfo(requestId,
                                                                                               matchmakerQueueInfos);
        lobbyEmitter.send(OutboundLobbyMessage.forSession(sessionId, matchmakerInfo));
    }

    void stageQueue(@Observes QueueUpdateEvent queueUpdateEvent) {
        dirtyQueues.put(queueUpdateEvent.queue(), queueUpdateEvent.matchmakerQueueInfo());
    }

}
