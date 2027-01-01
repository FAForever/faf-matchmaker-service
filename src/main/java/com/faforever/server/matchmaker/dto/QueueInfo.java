package com.faforever.server.matchmaker.dto;

import org.jspecify.annotations.Nullable;

public record QueueInfo(
        int id,
        String name,
        int teamSize,
        FeaturedMod featuredMod,
        Leaderboard leaderboard,
        @Nullable
        String params
) {

    public Queue asQueue() {
        return new Queue(id, name);
    }

}
