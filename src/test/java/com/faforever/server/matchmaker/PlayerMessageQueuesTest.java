package com.faforever.server.matchmaker;

import com.faforever.server.testutil.HeldExecutorService;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusComponentTest
class PlayerMessageQueuesTest {

    @Inject
    PlayerMessageQueues playerMessageQueues;
    @Inject
    @PlayerMessageExecutor
    HeldExecutorService executor;

    private final List<String> handled = new ArrayList<>();

    @Test
    void testPlayersTasksRunInOrderOneAtATime() {
        playerMessageQueues.submit(1, () -> handled.add("join"));
        playerMessageQueues.submit(1, () -> handled.add("leave"));

        assertEquals(1, executor.held());
        executor.runNext();
        assertEquals(List.of("join"), handled);
        assertEquals(1, executor.held());
        executor.runNext();
        assertEquals(List.of("join", "leave"), handled);
    }

    @Test
    void testDifferentPlayersTasksRunInParallel() {
        playerMessageQueues.submit(1, () -> handled.add("first"));
        playerMessageQueues.submit(2, () -> handled.add("second"));

        assertEquals(2, executor.held());
    }

    @Test
    void testFailedTaskDoesNotStopLaterTasks() {
        playerMessageQueues.submit(1, () -> {
            throw new IllegalStateException("broken");
        });
        playerMessageQueues.submit(1, () -> handled.add("leave"));

        executor.runNext();
        executor.runNext();

        assertEquals(List.of("leave"), handled);
    }

    @Test
    void testQueueRemovedOnceIdle() {
        playerMessageQueues.submit(1, () -> handled.add("join"));
        assertTrue(playerMessageQueues.hasQueuedTasks(1));

        executor.runNext();

        assertFalse(playerMessageQueues.hasQueuedTasks(1));
    }

    @Test
    void testTaskQueuedWhileRunningRunsAfter() {
        playerMessageQueues.submit(1, () -> {
            handled.add("join");
            playerMessageQueues.submit(1, () -> handled.add("leave"));
        });

        executor.runNext();
        executor.runNext();

        assertEquals(List.of("join", "leave"), handled);
        assertFalse(playerMessageQueues.hasQueuedTasks(1));
    }

    static class Producers {

        @Produces
        @Singleton
        @PlayerMessageExecutor
        HeldExecutorService playerMessageExecutor() {
            return new HeldExecutorService();
        }
    }
}
