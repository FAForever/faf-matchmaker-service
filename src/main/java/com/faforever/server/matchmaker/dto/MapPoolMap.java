package com.faforever.server.matchmaker.dto;

/// A map a matchmaker game can be played on.
public sealed interface MapPoolMap {

    int mapPoolMapVersionId();

    int weight();

    /// @param mapVersionId the map version the game history refers to
    record Uploaded(
            int mapPoolMapVersionId,
            int weight,
            int mapVersionId,
            String folderName
    ) implements MapPoolMap {}

    /// A map generated when a game is launched.
    ///
    /// @param params the [MapParams] as JSON, read when the map is chosen
    record Generated(
            int mapPoolMapVersionId,
            int weight,
            String params
    ) implements MapPoolMap {}
}
