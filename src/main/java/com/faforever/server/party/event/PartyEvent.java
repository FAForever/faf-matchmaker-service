package com.faforever.server.party.event;

import com.faforever.server.party.Party;

public sealed interface PartyEvent {

    Party party();

    record AddMember(
            Party party,
            int playerId
    ) implements PartyEvent {}

    record RemoveMember(
            Party party,
            int playerId
    ) implements PartyEvent {}

    record Disband(Party party) implements PartyEvent {}
}
