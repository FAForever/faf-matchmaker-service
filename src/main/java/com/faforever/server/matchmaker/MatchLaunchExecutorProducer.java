package com.faforever.server.matchmaker;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

@ApplicationScoped
class MatchLaunchExecutorProducer {

    // A launch mostly waits for the game service, so each gets a virtual thread
    @Produces
    @ApplicationScoped
    @MatchLaunchExecutor
    ExecutorService matchLaunchExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    // The launches waiting for the game service are abandoned; the game service times out their games itself
    void shutdown(@Disposes @MatchLaunchExecutor ExecutorService executor) {
        executor.shutdownNow();
    }

    // The timeouts only complete the launches, so one thread keeps up
    @Produces
    @ApplicationScoped
    @MatchLaunchScheduler
    ScheduledExecutorService matchLaunchScheduler() {
        return Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("match-launch-timeouts").daemon().factory());
    }

    void shutdown(@Disposes @MatchLaunchScheduler ScheduledExecutorService scheduler) {
        scheduler.shutdownNow();
    }
}
