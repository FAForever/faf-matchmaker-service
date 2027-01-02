package com.faforever.server.matchmaker.dto;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/// How a map of a map pool without an uploaded map version is generated, stored as JSON in `map_pool_map_version`,
/// for example `{"type": "neroxis", "version": "1.8.5", "spawns": 2, "size": 512}`.
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({@JsonSubTypes.Type(value = MapParams.Neroxis.class, name = "neroxis")})
public sealed interface MapParams {

    /// A map the Neroxis map generator creates from these parameters and a random seed.
    ///
    /// @param size the width of the map in pixels
    record Neroxis(
            String version,
            int spawns,
            int size
    ) implements MapParams {

        public Neroxis {
            if (size <= 0 || size % 64 != 0) {
                throw new IllegalArgumentException("Map size %d is not a positive multiple of 64".formatted(size));
            }
            if (spawns % 2 != 0) {
                throw new IllegalArgumentException("Spawns %d is not a multiple of 2".formatted(spawns));
            }
        }
    }
}
