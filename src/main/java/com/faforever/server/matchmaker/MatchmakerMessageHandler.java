package com.faforever.server.matchmaker;

import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.faforever.server.message.service.InboundLobbyMessage;
import com.faforever.server.party.PartyMemberRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
class MatchmakerMessageHandler {

    private final MatchmakerQueueRegistry matchmakerQueueRegistry;
    private final PartyMemberRegistry partyMemberRegistry;

    @Incoming("matchmaker-inbound")
    void handleMatchmakerMessage(InboundLobbyMessage<MatchmakerMessage.Client> message) {
        int playerId = message.playerId();
        switch (message.message()) {
            case MatchmakerMessage.GameMatchmakingRequest(
                    _, String queueName, MatchmakerState state
            ) -> partyMemberRegistry.getPartyIfOwner(playerId).ifPresentOrElse(party -> {
                switch (state) {
                    case STOP -> matchmakerQueueRegistry.removePartyFromQueue(party, queueName);
                    case START -> {
                        partyMemberRegistry.setPrimarySession(playerId, message.sessionId());
                        matchmakerQueueRegistry.addPartyToQueue(party, queueName);
                    }
                }
            }, () -> LOG.warn("Non party owner attempted to enter into queue"));
            case MatchmakerMessage.MatchmakerInfoRequest(String requestId) ->
                    matchmakerQueueRegistry.sendQueueInfo(requestId, message.sessionId());
            case MatchmakerMessage.IsReadyResponse _ -> {}
        }
    }

}
