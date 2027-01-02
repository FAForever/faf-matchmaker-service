package com.faforever.server.message.client;

import com.faforever.server.message.client.dto.MatchmakerQueueInfo;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import org.jspecify.annotations.Nullable;

import java.util.Set;

public sealed interface MatchmakerMessage {

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
    @JsonSubTypes({@JsonSubTypes.Type(value = GameMatchmakingRequest.class, name = GameMatchmakingRequest.COMMAND),
                   @JsonSubTypes.Type(value = MatchmakerInfoRequest.class, name = MatchmakerInfoRequest.COMMAND),
                   @JsonSubTypes.Type(value = IsReadyResponse.class, name = IsReadyResponse.COMMAND),})
    sealed interface Client extends MatchmakerMessage, LobbyMessage.Client {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
    @JsonSubTypes({@JsonSubTypes.Type(value = IsReadyRequest.class, name = IsReadyRequest.COMMAND),
                   @JsonSubTypes.Type(value = SearchInfo.class, name = SearchInfo.COMMAND),
                   @JsonSubTypes.Type(value = MatchmakerMatchFoundResponse.class,
                                      name = MatchmakerMatchFoundResponse.COMMAND),
                   @JsonSubTypes.Type(value = PotentialMatchInfo.class, name = PotentialMatchInfo.COMMAND),
                   @JsonSubTypes.Type(value = MatchmakerMatchCancelledResponse.class,
                                      name = MatchmakerMatchCancelledResponse.COMMAND),
                   @JsonSubTypes.Type(value = MatchmakerInfo.class, name = MatchmakerInfo.COMMAND),

    })
    sealed interface Server extends MatchmakerMessage, LobbyMessage.Server {}

    record GameMatchmakingRequest(
            String requestId,
            String queueName,
            MatchmakerState state
    ) implements Client {
        public static final String COMMAND = "game_matchmaking";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record IsReadyResponse(
            String requestId
    ) implements Client {
        public static final String COMMAND = "is_ready_response";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    record MatchmakerInfoRequest(
            String requestId
    ) implements Client {
        public static final String COMMAND = "matchmaker_info";

        @Override
        public String command() {
            return COMMAND;
        }
    }

    /// @param requestId the request this answers; left out of broadcast updates
    record MatchmakerInfo(
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Nullable
            String requestId,
            Set<MatchmakerQueueInfo> queues
    ) implements Server {
        public static final String COMMAND = "matchmaker_info";

        public MatchmakerInfo {
            queues = Set.copyOf(queues);
        }
    }

    record MatchmakerMatchFoundResponse(
            String queueName
    ) implements Server {
        public static final String COMMAND = "match_found";
    }

    /// Tells the players of a party outside the queue whether it would likely be matched if it joined the queue now.
    /// Sent when that changes, after the queue pops.
    record PotentialMatchInfo(
            String queueName,
            boolean potentialMatch
    ) implements Server {
        public static final String COMMAND = "potential_match";
    }

    /// @param gameId the game that failed to launch, if the game service created one
    record MatchmakerMatchCancelledResponse(
            @Nullable
            Integer gameId
    ) implements Server {
        public static final String COMMAND = "match_cancelled";
    }

    record SearchInfo(
            String queueName,
            MatchmakerState state
    ) implements Server {
        public static final String COMMAND = "search_info";
    }

    record IsReadyRequest(
            String gameName,
            String featuredMod,
            int responseTimeSeconds,
            String requestId
    ) implements Server {
        public static final String COMMAND = "is_ready";
    }
}
