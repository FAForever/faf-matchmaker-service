package com.faforever.server.matchmaker;

import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.matchmaker.dto.QueueInfo;
import com.faforever.server.matchmaker.event.QueueUpdateEvent;
import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.dto.MatchmakerQueueInfo;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.faforever.server.message.service.OutboundLobbyMessage;
import com.faforever.server.party.Party;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Event;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Slf4j
@Dependent
class MatchmakerQueue {

    private final QueueInfo queueInfo;

    private final Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> matchmakerEmitter;

    private final Event<QueueUpdateEvent> queueUpdateEvent;

    private final InstantSource instantSource;
    private final Map<Party, Instant> parties = new ConcurrentHashMap<>();
    private final Lock queueLock = new ReentrantLock();

    private Instant popTime = Instant.now();


    public MatchmakerQueue(QueueInfo queueInfo, @Channel(
                                   "lobby-outbound") Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> matchmakerEmitter,
                           Event<QueueUpdateEvent> queueUpdateEvent, InstantSource instantSource) {
        this.queueInfo = queueInfo;
        this.matchmakerEmitter = matchmakerEmitter;
        this.queueUpdateEvent = queueUpdateEvent;
        this.instantSource = instantSource;
    }

    @PreDestroy
    void removeAllParties() {
        parties.keySet().forEach(this::removeParty);
    }

    void addParty(Party party) {
        withLock(() -> {
            parties.computeIfAbsent(party, _ -> instantSource.instant());
            sendUpdate();
        });
        MatchmakerMessage.SearchInfo searchInfo = new MatchmakerMessage.SearchInfo(queueInfo.name(),
                                                                                   MatchmakerState.START);
        party.getMemberIds()
             .forEach(playerId -> matchmakerEmitter.send(OutboundLobbyMessage.forPlayer(playerId, searchInfo)));
    }

    void removeParty(Party party) {
        withLock(() -> {
            parties.remove(party);
            sendUpdate();
        });
        MatchmakerMessage.SearchInfo searchInfo = new MatchmakerMessage.SearchInfo(queueInfo.name(),
                                                                                   MatchmakerState.STOP);
        party.getMemberIds()
             .forEach(playerId -> matchmakerEmitter.send(OutboundLobbyMessage.forPlayer(playerId, searchInfo)));
    }

    boolean matches(QueueInfo queueInfo) {
        return Objects.equals(this.queueInfo, queueInfo);
    }

    void sendUpdate() {
        queueUpdateEvent.fire(new QueueUpdateEvent(queueInfo.asQueue(), asMessage()));
    }

    MatchmakerQueueInfo asMessage() {
        return new MatchmakerQueueInfo(queueInfo.name(), popTime.atOffset(ZoneOffset.UTC),
                                       Duration.between(instantSource.instant(), popTime), queueInfo.teamSize(),
                                       parties.keySet().stream().mapToInt(Party::getSize).sum());
    }

    private void withLock(Runnable action) {
        withLock(() -> {
            action.run();
            return null;
        });
    }

    private <T extends @Nullable Object> T withLock(Supplier<T> supplier) {
        queueLock.lock();
        try (MDCInterceptor.MDCScope _ = queueMdcScope()) {
            return supplier.get();
        } finally {
            queueLock.unlock();
        }
    }

    private MDCInterceptor.MDCScope queueMdcScope() {
        return MDCInterceptor.MDCScope.of(MDCInterceptor.QUEUE_ID, queueInfo.name());
    }

}
