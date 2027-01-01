package com.faforever.server.matchmaker.algorithm;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.List;

/// 1v1 matchmaker ported from the Python server's `StableMarriageMatchmaker`: pairs the searches with
/// [StableMarriage], each search on its own.
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class StableMarriageMatchmaker implements Matchmaker {

    private final StableMarriage stableMarriage;

    @Override
    public MatchmakerResult find(Collection<Search> searches, int teamSize, double ratingPeak) {
        if (teamSize != 1) {
            LOG.error("Invalid team size {} for the stable marriage matchmaker will be ignored", teamSize);
        }

        List<Team> teams = searches.stream().map(search -> new Team(List.of(search))).toList();
        StableMarriage.Result result = stableMarriage.match(teams);
        List<Search> unmatched = result.unmatched().stream().flatMap(team -> team.searches().stream()).toList();
        return new MatchmakerResult(result.matches(), unmatched);
    }
}
