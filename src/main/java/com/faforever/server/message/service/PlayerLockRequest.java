package com.faforever.server.message.service;

import com.faforever.server.matchmaker.GameType;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.time.Duration;

public record PlayerLockRequest(
        String requestId,
        int playerId,
        Action action
) {

    @JsonProperty("game_type")
    public String gameType() {
        return GameType.MATCHMAKER;
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME)
    @JsonSubTypes({
            @JsonSubTypes.Type(value = Action.Acquire.class, name = "acquire"),
            @JsonSubTypes.Type(value = Action.Release.class, name = "release"),
    })
    public sealed interface Action {
        record Acquire(
                @JsonFormat(shape = JsonFormat.Shape.NUMBER_INT)
                Duration secondsToExpiry
        ) implements Action {}

        record Release() implements Action {}
    }

}
