package com.faforever.server.matchmaker;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.message.service.PlayerLockRequest;
import com.faforever.server.message.service.PlayerLockResponse;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;

import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/// Locks players for matchmaker games in the game service, ported from the Python server's `LadderService` lock
/// handling. While a player holds the lock, the game service doesn't let them host, join or be launched into any other
/// game. Launching a matchmaker game consumes the locks of its players.
@Slf4j
@ApplicationScoped
class PlayerLocker {

    private final Emitter<PlayerLockRequest> playerLockEmitter;
    private final Duration lockDuration;
    private final Duration requestTimeout;
    private final ScheduledExecutorService scheduler;

    private final Map<String, CompletableFuture<LockAnswer>> pendingRequests = new ConcurrentHashMap<>();

    PlayerLocker(@Channel("player-lock-request") Emitter<PlayerLockRequest> playerLockEmitter,
                 @ConfigProperty(name = "faf.matchmaker-lock-duration") Duration lockDuration,
                 MatchmakerProperties matchmakerProperties,
                 @GameServiceTimeoutScheduler ScheduledExecutorService scheduler) {
        this.playerLockEmitter = playerLockEmitter;
        this.lockDuration = lockDuration;
        this.requestTimeout = matchmakerProperties.lockRequestTimeout();
        this.scheduler = scheduler;
    }

    /// What the game service answered a lock request.
    enum LockAnswer {
        LOCKED,
        /// The player is in another game or holds a lock for another game type
        REFUSED,
        /// No answer in time, or the request couldn't be sent
        UNANSWERED
    }

    /// The players whose lock requests weren't granted.
    record LockResult(
            Set<Integer> refused,
            Set<Integer> unanswered
    ) {

        LockResult {
            refused = Set.copyOf(refused);
            unanswered = Set.copyOf(unanswered);
        }

        Set<Integer> notLocked() {
            Set<Integer> notLocked = new HashSet<>(refused);
            notLocked.addAll(unanswered);
            return notLocked;
        }
    }

    /// Locks the players, or extends the locks they already hold.
    ///
    /// @return completes once the game service answered every request or [MatchmakerProperties#lockRequestTimeout]
    ///         passed
    CompletableFuture<LockResult> acquire(Collection<Integer> playerIds) {
        Map<Integer, CompletableFuture<LockAnswer>> answers = new LinkedHashMap<>();
        playerIds.forEach(playerId -> answers.put(playerId, requestLock(playerId)));
        return CompletableFuture.allOf(answers.values().toArray(CompletableFuture[]::new))
                                .thenApply(_ -> new LockResult(playersAnswered(answers, LockAnswer.REFUSED),
                                                               playersAnswered(answers, LockAnswer.UNANSWERED)));
    }

    private static Set<Integer> playersAnswered(Map<Integer, CompletableFuture<LockAnswer>> answers,
                                                LockAnswer lockAnswer) {
        return answers.entrySet()
                      .stream()
                      .filter(answer -> answer.getValue().join() == lockAnswer)
                      .map(Map.Entry::getKey)
                      .collect(Collectors.toSet());
    }

    private CompletableFuture<LockAnswer> requestLock(int playerId) {
        String requestId = UUID.randomUUID().toString();
        CompletableFuture<LockAnswer> answer = new CompletableFuture<>();
        pendingRequests.put(requestId, answer);
        ScheduledFuture<?> timeout = scheduler.schedule(() -> {
            if (answer.complete(LockAnswer.UNANSWERED)) {
                LOG.warn("No answer from the game service to the lock request of player {}", playerId);
            }
        }, requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
        answer.whenComplete((_, _) -> {
            pendingRequests.remove(requestId);
            timeout.cancel(false);
        });

        playerLockEmitter.send(new PlayerLockRequest(requestId, playerId,
                                                     new PlayerLockRequest.Action.Acquire(lockDuration)))
                         .whenComplete((_, failure) -> {
                             if (failure != null) {
                                 LOG.warn("Unable to send the lock request of player {}", playerId, failure);
                                 answer.complete(LockAnswer.UNANSWERED);
                             }
                         });
        return answer;
    }

    /// Releases the locks the players hold, without waiting for the game service; a lock that isn't released expires
    /// after `faf.matchmaker-lock-duration`.
    void release(Collection<Integer> playerIds) {
        playerIds.forEach(playerId -> playerLockEmitter.send(
                new PlayerLockRequest(UUID.randomUUID().toString(), playerId,
                                      new PlayerLockRequest.Action.Release())));
    }

    @Incoming("player-lock-response")
    void handleLockResponse(PlayerLockResponse response) {
        CompletableFuture<LockAnswer> answer = pendingRequests.remove(response.requestId());
        if (answer == null) {
            // Also the answers to releases, which nobody waits for
            LOG.debug("Dropping lock response nobody is waiting for: {}", response);
            return;
        }
        answer.complete(switch (response.state()) {
            case PlayerLockResponse.State.Accepted _ -> LockAnswer.LOCKED;
            case PlayerLockResponse.State.Rejected _ -> LockAnswer.REFUSED;
        });
    }
}
