package com.faforever.server.testutil;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

/// An [java.util.concurrent.ExecutorService] that holds its tasks until the test runs them, one at a time and in the
/// order they were executed.
public class HeldExecutorService extends AbstractExecutorService {

    private final Queue<Runnable> tasks = new ArrayDeque<>();

    public synchronized int held() {
        return tasks.size();
    }

    /// Runs the oldest held task on the calling thread.
    public void runNext() {
        Runnable task;
        synchronized (this) {
            task = tasks.poll();
        }
        if (task == null) {
            throw new IllegalStateException("No task held");
        }
        task.run();
    }

    @Override
    public synchronized void execute(Runnable command) {
        tasks.add(command);
    }

    @Override
    public void shutdown() {}

    @Override
    public synchronized List<Runnable> shutdownNow() {
        List<Runnable> held = List.copyOf(tasks);
        tasks.clear();
        return held;
    }

    @Override
    public boolean isShutdown() {
        return false;
    }

    @Override
    public boolean isTerminated() {
        return false;
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) {
        return true;
    }
}
