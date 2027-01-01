package com.faforever.server.matchmaker.algorithm;

import java.util.Collection;

public interface Matchmaker {

    /// Matches searches into games of two teams with `teamSize` players each.
    ///
    /// @param ratingPeak the rating most of the queue's players have; matchmakers may favour searches far from it,
    ///                   which would otherwise rarely find a game
    MatchmakerResult find(Collection<Search> searches, int teamSize, double ratingPeak);
}
