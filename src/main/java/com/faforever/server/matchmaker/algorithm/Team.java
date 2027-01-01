package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.party.dto.LeaderboardRating;

import java.util.List;
import java.util.stream.DoubleStream;

/// The searches that play on one side of a [Match].
public record Team(List<Search> searches) {

    public Team {
        if (searches.isEmpty()) {
            throw new IllegalArgumentException("A team needs at least one search");
        }
        searches = List.copyOf(searches);
    }

    public int size() {
        return searches.stream().mapToInt(Search::size).sum();
    }

    public double cumulativeRating() {
        return searches.stream().mapToDouble(Search::cumulativeRating).sum();
    }

    public double averageRating() {
        return cumulativeRating() / size();
    }

    DoubleStream displayedRatings() {
        return searches.stream()
                       .flatMap(search -> search.ratings().stream())
                       .mapToDouble(LeaderboardRating::displayedRating);
    }
}
