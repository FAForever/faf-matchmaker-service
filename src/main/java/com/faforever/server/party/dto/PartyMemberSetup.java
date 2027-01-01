package com.faforever.server.party.dto;

import java.util.Set;

public record PartyMemberSetup(
        int id,
        Set<LeaderboardRating> leaderboardRatings
) {
    public PartyMemberSetup {
        leaderboardRatings = Set.copyOf(leaderboardRatings);
    }
}
