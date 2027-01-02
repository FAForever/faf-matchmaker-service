package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.matchmaker.dto.SearchRating;
import com.faforever.server.party.Party;

import java.util.Map;

/// One party's entry in a matchmaker queue.
///
/// `Party` compares by identity, so searches of two parties with the same ratings stay distinct.
///
/// @param playerRatings                the ratings of the party's players on the queue's leaderboard
/// @param failedMatchingAttempts how many times the matchmaker ran while this search was queued without matching it;
///                               the game quality rises with it so waiting parties match eventually
public record Search(
        Party party,
        Map<Party.Player, SearchRating> playerRatings,
        int failedMatchingAttempts
) {

    public Search {
        if (playerRatings.isEmpty()) {
            throw new IllegalArgumentException("A search needs at least one player");
        }
        playerRatings = Map.copyOf(playerRatings);
    }

    public int size() {
        return playerRatings.size();
    }

    public double cumulativeDisplayedRating() {
        return playerRatings.values().stream().mapToDouble(SearchRating::displayedRating).sum();
    }

    public double averageDisplayedRating() {
        return cumulativeDisplayedRating() / size();
    }

    /// Only the displayed ratings, which is what the matchmakers' debug logs need
    @Override
    public String toString() {
        return "Search(" +
               playerRatings.values().stream().map(SearchRating::displayedRating).toList() +
               ", failedAttempts="
               + failedMatchingAttempts + ")";
    }
}
