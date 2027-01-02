package com.faforever.server.matchmaker;

import com.faforever.server.matchmaker.dto.Queue;
import com.faforever.server.matchmaker.dto.QueueInfo;
import com.faforever.server.matchmaker.event.MatchFoundEvent;
import com.faforever.server.matchmaker.event.QueueUpdateEvent;
import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.dto.MatchmakerQueueInfo;
import com.faforever.server.message.service.OutboundLobbyMessage;
import com.faforever.server.message.service.PlayerLockRequest;
import com.faforever.server.party.Party;
import com.faforever.server.party.event.PartyEvent;
import io.micrometer.core.annotation.Timed;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

import java.time.Duration;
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
    private final Emitter<PlayerLockRequest> playerLockEmitter;

    private final Duration lockDuration;

    private final Map<String, MatchmakerQueue> matchmakerQueues = new ConcurrentHashMap<>();
    private final Map<Queue, MatchmakerQueueInfo> dirtyQueues = new ConcurrentHashMap<>();

    public MatchmakerQueueRegistry(MatchmakerQueueFactory matchmakerQueueFactory,
                                   MatchmakerQueueRegistryRepository matchmakerQueueRegistryRepository, @Channel(
                    "lobby-outbound") Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> lobbyEmitter,
                                   @Channel("player-lock-request") Emitter<PlayerLockRequest> playerLockEmitter,
                                   @ConfigProperty(name = "faf.matchmaker-lock-duration") Duration lockDuration) {
        this.matchmakerQueueFactory = matchmakerQueueFactory;
        this.matchmakerQueueRegistryRepository = matchmakerQueueRegistryRepository;
        this.lobbyEmitter = lobbyEmitter;
        this.playerLockEmitter = playerLockEmitter;
        this.lockDuration = lockDuration;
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

    void onPartyEvent(@Observes PartyEvent partyEvent) {
        Party party = partyEvent.party();
        switch (partyEvent) {
            case PartyEvent.RemoveMember _, PartyEvent.AddMember _, PartyEvent.Disband _ ->
                    matchmakerQueues.values().forEach(matchmakerQueue -> matchmakerQueue.removeParty(party));
        }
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

        matchmakerQueue.addParty(party);
    }

    void removePartyFromQueue(Party party, String queueName) {
        MatchmakerQueue matchmakerQueue = matchmakerQueues.get(queueName);
        if (matchmakerQueue == null) {
            LOG.warn("Matchmaker queue {} no longer exists", queueName);
            return;
        }

        matchmakerQueue.removeParty(party);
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

    private class PartyLock {

        private final Party party;
        private final Set<Integer> playerIds;

        private final Set<MatchmakerQueue> queues = ConcurrentHashMap.newKeySet();
        private final Set<Integer> acquiredLocks = ConcurrentHashMap.newKeySet();


        private PartyLock(Party party) {
            this.party = party;
            this.playerIds = Set.copyOf(party.getMemberIds());
        }

        private void acquire() {
            playerIds.forEach(playerId -> playerLockEmitter.send(
                    new PlayerLockRequest(String.valueOf(playerId), playerId,
                                          new PlayerLockRequest.Action.Acquire(lockDuration))));
        }

        private void release() {
            playerIds.forEach(playerId -> playerLockEmitter.send(
                    new PlayerLockRequest(String.valueOf(playerId), playerId, new PlayerLockRequest.Action.Release())));
            acquiredLocks.clear();
        }
    }

}
