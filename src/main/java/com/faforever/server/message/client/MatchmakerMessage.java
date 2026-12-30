package com.faforever.server.message.client;

import com.faforever.server.message.client.dto.MatchmakerQueue;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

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

    record MatchmakerInfo(
            Set<MatchmakerQueue> queues
    ) implements Server {
        public static final String COMMAND = "matchmaker_info";
    }

    record MatchmakerMatchFoundResponse(
            String queueName
    ) implements Server {
        public static final String COMMAND = "match_found";
    }

    record MatchmakerMatchCancelledResponse() implements Server {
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
