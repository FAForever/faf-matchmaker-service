package com.faforever.server.party.event;

public sealed interface PartyEvent {

    sealed interface MemberChange extends PartyEvent {

        record Add(int ownerId, int playerId) implements MemberChange {}

        record Remove(int ownerId, int playerId) implements MemberChange {}

    }

}
