package com.faforever.server.matchmaker.dto;

import org.jspecify.annotations.Nullable;

import java.util.List;

/// A map pool of a queue, used for the games whose rating is within the bounds.
public record QueueMapPool(
        int mapPoolId,
        @Nullable
        Integer minRating,
        @Nullable
        Integer maxRating,
        List<MapPoolMap> maps
) {

    public QueueMapPool {
        maps = List.copyOf(maps);
    }

    public boolean covers(double rating) {
        return (minRating == null || rating >= minRating) && (maxRating == null || rating <= maxRating);
    }
}
