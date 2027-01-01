package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.matchmaker.dto.QueueInfo;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;

/// Picks the matchmaker for a queue. As in the Python server, 1v1 queues use the [StableMarriageMatchmaker] and
/// every other queue the [TeamMatchmaker].
@ApplicationScoped
@RequiredArgsConstructor
public class MatchmakerSelector {

    private final TeamMatchmaker teamMatchmaker;
    private final StableMarriageMatchmaker stableMarriageMatchmaker;

    public Matchmaker select(QueueInfo queueInfo) {
        return queueInfo.teamSize() == 1 ? stableMarriageMatchmaker : teamMatchmaker;
    }
}
