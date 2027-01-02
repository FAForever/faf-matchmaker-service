package com.faforever.server.matchmaker.event;

import com.faforever.server.matchmaker.dto.Queue;
import com.faforever.server.party.Party;

import java.util.Set;

/// The matchmaker of `queue` matched `parties` into a game, so they stop searching in the other queues.
public record MatchFoundEvent(
        Queue queue,
        Set<Party> parties
) {

    public MatchFoundEvent {
        parties = Set.copyOf(parties);
    }
}
