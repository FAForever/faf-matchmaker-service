package com.faforever.server.message.client;

import com.faforever.server.message.client.dto.PartyMember;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.Collection;
import java.util.List;
import java.util.Set;

public sealed interface PartyMessage {

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
    @JsonSubTypes({@JsonSubTypes.Type(value = InviteToPartyRequest.class, name = InviteToPartyRequest.COMMAND),
                   @JsonSubTypes.Type(value = AcceptInviteToPartyRequest.class,
                                      name = AcceptInviteToPartyRequest.COMMAND),
                   @JsonSubTypes.Type(value = KickPlayerFromPartyRequest.class,
                                      name = KickPlayerFromPartyRequest.COMMAND),
                   @JsonSubTypes.Type(value = SelectPartyFactionsRequest.class,
                                      name = SelectPartyFactionsRequest.COMMAND),
                   @JsonSubTypes.Type(value = ReadyPartyRequest.class, name = ReadyPartyRequest.COMMAND),
                   @JsonSubTypes.Type(value = UnreadyPartyRequest.class, name = UnreadyPartyRequest.COMMAND),
                   @JsonSubTypes.Type(value = LeavePartyRequest.class, name = LeavePartyRequest.COMMAND),
    })
    sealed interface Client extends PartyMessage, LobbyMessage.Client {

        String requestId();

        String command();

    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
    @JsonSubTypes({@JsonSubTypes.Type(value = PartyKick.class, name = PartyKick.COMMAND),
                   @JsonSubTypes.Type(value = PartyInvite.class, name = PartyInvite.COMMAND),
                   @JsonSubTypes.Type(value = PartyInfo.class, name = PartyInfo.COMMAND),
    })
    sealed interface Server extends PartyMessage, LobbyMessage.Server {}

    record InviteToPartyRequest(
            String requestId,
            int recipientId
    ) implements Client {
        public static final String COMMAND = "invite_to_party";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record AcceptInviteToPartyRequest(
            String requestId,
            int senderId
    ) implements Client {
        public static final String COMMAND = "accept_party_invite";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record KickPlayerFromPartyRequest(
            String requestId,
            int kickedPlayerId
    ) implements Client {
        public static final String COMMAND = "kick_player_from_party";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record ReadyPartyRequest(
            String requestId
    ) implements Client {
        public static final String COMMAND = "ready_party";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record UnreadyPartyRequest(
            String requestId
    ) implements Client {
        public static final String COMMAND = "unready_party";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record LeavePartyRequest(
            String requestId
    ) implements Client {
        public static final String COMMAND = "leave_party";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record SelectPartyFactionsRequest(
            String requestId,
            Set<Faction> factions
    ) implements Client {
        public static final String COMMAND = "set_party_factions";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record PartyInvite(
            @JsonProperty("sender")
            int senderId
    ) implements Server {
        public static final String COMMAND = "party_invite";}

    record PartyKick() implements Server {
        public static final String COMMAND = "kicked_from_party";}

    record PartyInfo(
            @JsonProperty("owner")
            int ownerId,
            Collection<PartyMember> members
    ) implements Server {
        public static final String COMMAND = "update_party";}
}
