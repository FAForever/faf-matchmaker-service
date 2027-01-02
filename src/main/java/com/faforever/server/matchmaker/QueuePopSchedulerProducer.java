package com.faforever.server.matchmaker;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

@ApplicationScoped
class QueuePopSchedulerProducer {

    // A pop only runs the matchmaker and hands the launches to the launch executor, so the queues can take turns
    @Produces
    @ApplicationScoped
    @QueuePopScheduler
    ScheduledExecutorService queuePopScheduler() {
        return Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("matchmaker-queue-pops").daemon().factory());
    }

    void shutdown(@Disposes @QueuePopScheduler ScheduledExecutorService scheduler) {
        scheduler.shutdownNow();
    }
}
