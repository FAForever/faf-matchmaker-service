package com.faforever.server.matchmaker.algorithm;

import java.util.Collection;

public interface Matchmaker {

    /// Matches searches into games of two teams with `teamSize` players each.
    MatchmakerResult find(Collection<Search> searches, int teamSize, int leaderbaordId);
}
