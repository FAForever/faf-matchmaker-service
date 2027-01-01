package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.party.Party;
import com.faforever.server.party.dto.LeaderboardRating;

import java.util.List;

/// One party's entry in a matchmaker queue.
///
/// Immutable, so the total and average rating are computed once: the matchmakers read them on every comparison while
/// sorting and building games. Searches compare by identity, so searches with the same party and ratings stay
/// distinct.
public final class Search {

    private final Party party;
    private final List<LeaderboardRating> ratings;
    private final int failedMatchingAttempts;
    private final double cumulativeRating;
    private final double averageRating;

    /// @param ratings                the ratings of the party's players on the queue's leaderboard
    /// @param failedMatchingAttempts how many times the matchmaker ran while this search was queued without matching
    ///                               it; the game quality rises with it so waiting parties match eventually
    public Search(Party party, List<LeaderboardRating> ratings, int failedMatchingAttempts) {
        if (ratings.isEmpty()) {
            throw new IllegalArgumentException("A search needs at least one player");
        }
        this.party = party;
        this.ratings = List.copyOf(ratings);
        this.failedMatchingAttempts = failedMatchingAttempts;
        this.cumulativeRating = this.ratings.stream().mapToDouble(LeaderboardRating::displayedRating).sum();
        this.averageRating = cumulativeRating / this.ratings.size();
    }

    public Party party() {
        return party;
    }

    public List<LeaderboardRating> ratings() {
        return ratings;
    }

    public int failedMatchingAttempts() {
        return failedMatchingAttempts;
    }

    public int size() {
        return ratings.size();
    }

    public double cumulativeRating() {
        return cumulativeRating;
    }

    public double averageRating() {
        return averageRating;
    }

    /// Only the displayed ratings, which is what the matchmakers' debug logs need
    @Override
    public String toString() {
        return "Search(" + ratings.stream().map(LeaderboardRating::displayedRating).toList() + ", failedAttempts="
               + failedMatchingAttempts + ")";
    }
}
