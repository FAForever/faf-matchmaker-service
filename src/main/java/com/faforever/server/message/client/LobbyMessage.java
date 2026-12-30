package com.faforever.server.message.client;

public sealed interface LobbyMessage permits LobbyMessage.Client, LobbyMessage.Server {


    sealed interface Server extends LobbyMessage permits MatchmakerMessage.Server, PartyMessage.Server, VetoMessage.Server {}

    sealed interface Client extends LobbyMessage permits MatchmakerMessage.Client, PartyMessage.Client, VetoMessage.Client {

        String requestId();

        String command();

    }
}
