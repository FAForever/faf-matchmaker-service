package com.faforever.server.matchmaker.dto;

import org.jspecify.annotations.Nullable;

public record Leaderboard(
        int id,
        String technicalName,
        @Nullable
        Leaderboard initializer
) {}
