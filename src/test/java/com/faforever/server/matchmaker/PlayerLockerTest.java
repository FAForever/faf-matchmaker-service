package com.faforever.server.matchmaker;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.message.service.PlayerLockRequest;
import com.faforever.server.message.service.PlayerLockResponse;
import com.faforever.server.testutil.ManualScheduledExecutorService;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlayerLockerTest {

    private static final Duration LOCK_DURATION = Duration.ofMinutes(1);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final Emitter<PlayerLockRequest> emitter = mock();
    private final ManualScheduledExecutorService scheduler = new ManualScheduledExecutorService();
    private PlayerLocker playerLocker;

    @BeforeEach
    void setUp() {
        MatchmakerProperties properties = mock();
        when(properties.lockRequestTimeout()).thenReturn(REQUEST_TIMEOUT);
        when(emitter.send(any(PlayerLockRequest.class))).thenReturn(CompletableFuture.completedFuture(null));
        playerLocker = new PlayerLocker(emitter, LOCK_DURATION, properties, scheduler);
    }

    /// The requests sent so far, by player.
    private Map<Integer, PlayerLockRequest> sentRequests(int count) {
        ArgumentCaptor<PlayerLockRequest> captor = ArgumentCaptor.forClass(PlayerLockRequest.class);
        verify(emitter, times(count)).send(captor.capture());
        return captor.getAllValues()
                     .stream()
                     .collect(Collectors.toMap(PlayerLockRequest::playerId, Function.identity()));
    }

    private static PlayerLockRequest forPlayer(Map<Integer, PlayerLockRequest> requests, int playerId) {
        return Objects.requireNonNull(requests.get(playerId));
    }

    private void answer(PlayerLockRequest request, PlayerLockResponse.State state) {
        playerLocker.handleLockResponse(new PlayerLockResponse(request.requestId(), state));
    }

    @Test
    void testAllPlayersLocked() {
        CompletableFuture<PlayerLocker.LockResult> result = playerLocker.acquire(Set.of(1, 2));

        Map<Integer, PlayerLockRequest> requests = sentRequests(2);
        answer(forPlayer(requests, 1), new PlayerLockResponse.State.Accepted());
        assertFalse(result.isDone());
        answer(forPlayer(requests, 2), new PlayerLockResponse.State.Accepted());

        assertEquals(new PlayerLocker.LockResult(Set.of(), Set.of()), result.join());
        assertEquals(new PlayerLockRequest.Action.Acquire(LOCK_DURATION), forPlayer(requests, 1).action());
        assertNotEquals(forPlayer(requests, 1).requestId(), forPlayer(requests, 2).requestId());
    }

    @Test
    void testRefusedPlayerNotLocked() {
        CompletableFuture<PlayerLocker.LockResult> result = playerLocker.acquire(Set.of(1, 2));

        Map<Integer, PlayerLockRequest> requests = sentRequests(2);
        answer(forPlayer(requests, 1), new PlayerLockResponse.State.Accepted());
        answer(forPlayer(requests, 2), new PlayerLockResponse.State.Rejected());

        assertEquals(new PlayerLocker.LockResult(Set.of(2), Set.of()), result.join());
        assertEquals(Set.of(2), result.join().notLocked());
    }

    @Test
    void testUnansweredPlayerNotLockedAfterTimeout() {
        CompletableFuture<PlayerLocker.LockResult> result = playerLocker.acquire(Set.of(1, 2));
        answer(forPlayer(sentRequests(2), 1), new PlayerLockResponse.State.Accepted());

        scheduler.advance(REQUEST_TIMEOUT.minusMillis(1));
        assertFalse(result.isDone());

        scheduler.advance(Duration.ofMillis(1));
        assertEquals(new PlayerLocker.LockResult(Set.of(), Set.of(2)), result.join());
    }

    @Test
    void testAnswerCancelsTimeout() {
        CompletableFuture<PlayerLocker.LockResult> result = playerLocker.acquire(Set.of(1));
        answer(forPlayer(sentRequests(1), 1), new PlayerLockResponse.State.Accepted());

        scheduler.advance(REQUEST_TIMEOUT);

        assertEquals(Set.of(), result.join().notLocked());
    }

    @Test
    void testUnsentRequestNotLocked() {
        when(emitter.send(any(PlayerLockRequest.class))).thenReturn(
                CompletableFuture.failedFuture(new IllegalStateException("nacked")));

        assertEquals(new PlayerLocker.LockResult(Set.of(), Set.of(1)), playerLocker.acquire(Set.of(1)).join());
    }

    @Test
    void testLateAnswerIgnored() {
        CompletableFuture<PlayerLocker.LockResult> result = playerLocker.acquire(Set.of(1));
        PlayerLockRequest request = forPlayer(sentRequests(1), 1);
        scheduler.advance(REQUEST_TIMEOUT);

        answer(request, new PlayerLockResponse.State.Accepted());

        assertEquals(Set.of(1), result.join().unanswered());
    }

    @Test
    void testNoPlayersLockedRightAway() {
        assertEquals(Set.of(), playerLocker.acquire(Set.of()).join().notLocked());
    }

    @Test
    void testReleaseSendsReleases() {
        playerLocker.release(List.of(1, 2));

        ArgumentCaptor<PlayerLockRequest> captor = ArgumentCaptor.forClass(PlayerLockRequest.class);
        verify(emitter, times(2)).send(captor.capture());
        assertEquals(Set.of(1, 2), captor.getAllValues()
                                         .stream()
                                         .map(PlayerLockRequest::playerId)
                                         .collect(Collectors.toSet()));
        captor.getAllValues()
              .forEach(request -> assertInstanceOf(PlayerLockRequest.Action.Release.class, request.action()));
    }
}
