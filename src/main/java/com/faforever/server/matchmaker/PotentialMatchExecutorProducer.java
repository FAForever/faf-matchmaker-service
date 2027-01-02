package com.faforever.server.matchmaker;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@ApplicationScoped
class PotentialMatchExecutorProducer {

    // The simulations only compute, so more threads than processors wouldn't finish them sooner
    @Produces
    @ApplicationScoped
    @PotentialMatchExecutor
    ExecutorService potentialMatchExecutor() {
        return Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors(),
                                            Thread.ofPlatform().name("potential-match-", 0).daemon().factory());
    }

    void shutdown(@Disposes @PotentialMatchExecutor ExecutorService executor) {
        executor.shutdownNow();
    }
}
