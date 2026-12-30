package com.faforever.server.message.service;

import com.faforever.server.message.client.LobbyMessage;
import com.faforever.server.message.client.MatchmakerMessage;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

public record OutboundLobbyMessage<T extends LobbyMessage.Server>(
        OutboundTarget target,
        @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
        T message
) {

    public static <T extends LobbyMessage.Server> OutboundLobbyMessage<T> forPlayer(int playerId, T message) {
        return new OutboundLobbyMessage<>(new OutboundTarget.Player(playerId), message);
    }

    public static <T extends LobbyMessage.Server> OutboundLobbyMessage<T> forSession(long sessionId, T message) {
        return new OutboundLobbyMessage<>(new OutboundTarget.Session(sessionId), message);
    }

    public static <T extends LobbyMessage.Server> OutboundLobbyMessage<T> forAll(T message) {
        return new OutboundLobbyMessage<>(new OutboundTarget.All(), message);
    }
}
