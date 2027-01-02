package com.faforever.server.party.dto;

import org.jspecify.annotations.Nullable;

/// @param clanTag the tag of the player's clan, if they are in one
public record PlayerName(
        String name,
        @Nullable
        String clanTag
) {}
