package com.faforever.server.matchmaker.event;

import com.faforever.server.matchmaker.dto.Queue;
import com.faforever.server.message.client.dto.MatchmakerQueueInfo;

public record QueueUpdateEvent(
        Queue queue,
        MatchmakerQueueInfo matchmakerQueueInfo
) {
}
