package com.faforever.server.matchmaker;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@ApplicationScoped
class PlayerMessageExecutorProducer {

    // Handling a message mostly waits for the game service, so each gets a virtual thread
    @Produces
    @ApplicationScoped
    @PlayerMessageExecutor
    ExecutorService playerMessageExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    void shutdown(@Disposes @PlayerMessageExecutor ExecutorService executor) {
        executor.shutdownNow();
    }
}
