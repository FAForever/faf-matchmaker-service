package com.faforever.server.message.client.dto;

import java.time.Duration;
import java.time.OffsetDateTime;

public record MatchmakerQueueInfo(
        String queueName,
        OffsetDateTime popTime,
        Duration secondsUntilPop,
        int teamSize,
        int numberOfPlayers
) {
}
