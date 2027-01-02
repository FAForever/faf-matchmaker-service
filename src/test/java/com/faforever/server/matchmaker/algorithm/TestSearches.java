package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.matchmaker.dto.SearchRating;
import com.faforever.server.party.Party;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;

/// Searches of parties whose players are mocks, as only their ratings matter to the matchmakers.
final class TestSearches {

    private TestSearches() {}

    static Search search(List<SearchRating> ratings, int failedMatchingAttempts) {
        Map<Party.Player, SearchRating> playerRatings = new LinkedHashMap<>();
        ratings.forEach(rating -> playerRatings.put(mock(Party.Player.class), rating));
        return new Search(mock(Party.class), playerRatings, failedMatchingAttempts);
    }
}
