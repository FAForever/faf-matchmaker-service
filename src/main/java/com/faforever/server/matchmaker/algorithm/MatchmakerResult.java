package com.faforever.server.matchmaker.algorithm;

import java.util.List;

/// @param matches   the games to launch
/// @param unmatched the searches that stay in the queue
public record MatchmakerResult(
        List<Match> matches,
        List<Search> unmatched
) {

    public MatchmakerResult {
        matches = List.copyOf(matches);
        unmatched = List.copyOf(unmatched);
    }
}
