package com.faforever.server.matchmaker;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/// Handles each player's messages one at a time, in the order they arrived, and different players' messages in
/// parallel. Joining a queue waits for the game service to lock the players, which then only holds up the player
/// joining, while a player's later leaving still can't overtake their joining.
@Slf4j
@ApplicationScoped
class PlayerMessageQueues {

    private final ExecutorService executor;

    /// By player, the last of their tasks; removed once it finished and no other was queued behind it
    private final Map<Integer, CompletableFuture<Void>> lastTasks = new ConcurrentHashMap<>();

    PlayerMessageQueues(@PlayerMessageExecutor ExecutorService executor) {
        this.executor = executor;
    }

    /// Runs the task once the player's earlier tasks finished.
    void submit(int playerId, Runnable task) {
        CompletableFuture<Void> queued = lastTasks.compute(playerId, (_, lastTask) -> {
            CompletableFuture<Void> previous = lastTask == null ? CompletableFuture.completedFuture(null) : lastTask;
            return previous.thenRunAsync(() -> run(playerId, task), executor);
        });
        queued.whenComplete((_, _) -> lastTasks.remove(playerId, queued));
    }

    /// Failures are logged rather than passed on, so they don't stop the player's later tasks.
    private static void run(int playerId, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            LOG.error("Unable to handle a message of player {}", playerId, e);
        }
    }

    boolean hasQueuedTasks(int playerId) {
        return lastTasks.containsKey(playerId);
    }
}
