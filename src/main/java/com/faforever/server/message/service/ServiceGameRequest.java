package com.faforever.server.message.service;

import com.faforever.server.matchmaker.GameType;
import com.faforever.server.message.client.Faction;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public record ServiceGameRequest(
        String requestId,
        String gameTitle,
        String mapName,
        Map<String, String> gameOptions,
        int leaderboardId,
        int featuredModId,
        int hostId,
        Collection<LaunchParameters> playerLaunchParameters
) {

    public ServiceGameRequest {
        playerLaunchParameters = List.copyOf(playerLaunchParameters);
    }

    @JsonProperty("game_type")
    public String gameType() {
        return GameType.MATCHMAKER;
    }

    public record LaunchParameters(
            long sessionId,
            int playerId,
            int mapPosition,
            int team,
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            Faction faction
    ) {}

}
