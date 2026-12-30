package com.faforever.server.message.client;

import com.faforever.server.message.client.dto.VetoData;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.List;

public sealed interface VetoMessage {

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
    @JsonSubTypes({@JsonSubTypes.Type(value = SetPlayerVetoesRequest.class, name = SetPlayerVetoesRequest.COMMAND),})
    sealed interface Client extends VetoMessage, LobbyMessage.Client {

        String requestId();

        String command();

    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
    @JsonSubTypes({@JsonSubTypes.Type(value = VetoesChangedInfo.class, name = VetoesChangedInfo.COMMAND),})
    sealed interface Server extends VetoMessage, LobbyMessage.Server {}

    record SetPlayerVetoesRequest(
            String requestId,
            List<VetoData> vetoes
    ) implements Client {
        public static final String COMMAND = "set_player_vetoes";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record VetoesChangedInfo(
            boolean forced,
            List<VetoData> vetoes
    ) implements Server {
        public static final String COMMAND = "vetoes_changed";
    }
}
