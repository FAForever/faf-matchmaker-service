package com.faforever.server.matchmaker.dto;

public record SearchRating(
        int totalGames,
        double mean,
        double deviation
) {

    public double displayedRating() {
        return mean - deviation * 3;
    }

}
