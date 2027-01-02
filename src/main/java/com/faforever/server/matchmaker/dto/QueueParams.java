package com.faforever.server.matchmaker.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/// The parameters of a matchmaker queue, stored as JSON in `matchmaker_queue.params`, for example
/// `{"GameOptions": {"Share": "ShareUntilDeath", "UnitCap": 1000}}`.
///
/// @param gameOptions the lobby options of the queue's games, passed to the game service as they are; values that
///                    aren't strings are read as their text
@JsonIgnoreProperties(ignoreUnknown = true)
public record QueueParams(
        @JsonProperty("GameOptions")
        Map<String, String> gameOptions
) {

    public QueueParams(@Nullable Map<String, String> gameOptions) {
        this.gameOptions = gameOptions == null ? Map.of() : Map.copyOf(gameOptions);
    }
}
