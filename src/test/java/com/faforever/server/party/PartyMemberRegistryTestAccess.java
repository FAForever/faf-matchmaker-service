package com.faforever.server.party;

import jakarta.enterprise.context.ApplicationScoped;

/// Lets the integration tests, outside this package, see sessions and ratings
@ApplicationScoped
public class PartyMemberRegistryTestAccess {

    private final PartyMemberRegistry partyMemberRegistry;

    PartyMemberRegistryTestAccess(PartyMemberRegistry partyMemberRegistry) {
        this.partyMemberRegistry = partyMemberRegistry;
    }

    public boolean hasSession(long sessionId) {
        return partyMemberRegistry.getSessionMap().containsKey(sessionId);
    }
}
