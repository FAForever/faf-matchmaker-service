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
    private final PlayerMessageQueues playerMessageQueues;

    /// Joining or leaving a queue is handled on the player's message queue, as joining waits for the game service to
    /// lock the players; the message is acknowledged once queued.
    @Incoming("matchmaker-inbound")
    void handleMatchmakerMessage(InboundLobbyMessage<MatchmakerMessage.Client> message) {
        int playerId = message.playerId();
        switch (message.message()) {
            case MatchmakerMessage.GameMatchmakingRequest request -> playerMessageQueues.submit(
                    playerId, () -> handleMatchmakingRequest(playerId, message.sessionId(), request));
            case MatchmakerMessage.MatchmakerInfoRequest(String requestId) ->
                    matchmakerQueueRegistry.sendQueueInfo(requestId, message.sessionId());
            case MatchmakerMessage.IsReadyResponse _ -> {}
        }
    }

    private void handleMatchmakingRequest(int playerId, long sessionId,
                                          MatchmakerMessage.GameMatchmakingRequest request) {
        String queueName = request.queueName();
        partyMemberRegistry.getPartyIfOwner(playerId).ifPresentOrElse(party -> {
            switch (request.state()) {
                case MatchmakerState.STOP -> matchmakerQueueRegistry.removePartyFromQueue(party, queueName);
                case MatchmakerState.START -> {
                    partyMemberRegistry.setPrimarySession(playerId, sessionId);
                    matchmakerQueueRegistry.addPartyToQueue(party, queueName);
                }
            }
        }, () -> LOG.warn("Non party owner attempted to change queue state"));
    }

}
