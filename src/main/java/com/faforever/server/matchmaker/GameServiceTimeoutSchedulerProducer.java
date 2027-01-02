package com.faforever.server.matchmaker;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

@ApplicationScoped
class GameServiceTimeoutSchedulerProducer {

    // The timeouts only complete the launches and lock requests, so one thread keeps up
    @Produces
    @ApplicationScoped
    @GameServiceTimeoutScheduler
    ScheduledExecutorService gameServiceTimeoutScheduler() {
        return Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("game-service-timeouts").daemon().factory());
    }

    void shutdown(@Disposes @GameServiceTimeoutScheduler ScheduledExecutorService scheduler) {
        scheduler.shutdownNow();
    }
}
