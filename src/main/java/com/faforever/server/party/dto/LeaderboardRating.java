package com.faforever.server.party.dto;

public record LeaderboardRating(
        int leaderboardId,
        int totalGames,
        double mean,
        double deviation
) {

    public double displayedRating() {
        return mean - deviation * 3;
    }

}
