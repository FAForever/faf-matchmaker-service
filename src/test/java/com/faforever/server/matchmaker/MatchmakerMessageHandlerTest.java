package com.faforever.server.matchmaker;

import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.faforever.server.message.service.InboundLobbyMessage;
import com.faforever.server.party.Party;
import com.faforever.server.party.PartyMemberRegistry;
import com.faforever.server.testutil.CallerThreadExecutorService;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@QuarkusComponentTest(PlayerMessageQueues.class)
class MatchmakerMessageHandlerTest {

    private static final int PLAYER_ID = 1;
    private static final long SESSION_ID = 2;
    private static final String QUEUE_NAME = "ladder1v1";

    @Inject
    MatchmakerMessageHandler matchmakerMessageHandler;

    @InjectMock
    MatchmakerQueueRegistry matchmakerQueueRegistry;
    @InjectMock
    PartyMemberRegistry partyMemberRegistry;

    private final Party party = mock();

    private void send(MatchmakerState state) {
        matchmakerMessageHandler.handleMatchmakerMessage(new InboundLobbyMessage<>(
                SESSION_ID, PLAYER_ID, new MatchmakerMessage.GameMatchmakingRequest("request", QUEUE_NAME, state)));
    }

    @Test
    void testOwnerJoiningQueueMakesSessionPrimary() {
        when(partyMemberRegistry.getPartyIfOwner(PLAYER_ID)).thenReturn(Optional.of(party));

        send(MatchmakerState.START);

        InOrder inOrder = inOrder(partyMemberRegistry, matchmakerQueueRegistry);
        inOrder.verify(partyMemberRegistry).setPrimarySession(PLAYER_ID, SESSION_ID);
        inOrder.verify(matchmakerQueueRegistry).addPartyToQueue(party, QUEUE_NAME);
    }

    @Test
    void testOwnerLeavingQueueKeepsPrimarySession() {
        when(partyMemberRegistry.getPartyIfOwner(PLAYER_ID)).thenReturn(Optional.of(party));

        send(MatchmakerState.STOP);

        verify(matchmakerQueueRegistry).removePartyFromQueue(party, QUEUE_NAME);
        verify(partyMemberRegistry, never()).setPrimarySession(anyInt(), anyLong());
    }

    @Test
    void testNonOwnerJoiningQueueIgnored() {
        when(partyMemberRegistry.getPartyIfOwner(PLAYER_ID)).thenReturn(Optional.empty());

        send(MatchmakerState.START);

        verifyNoInteractions(matchmakerQueueRegistry);
        verify(partyMemberRegistry, never()).setPrimarySession(anyInt(), anyLong());
    }

    @Test
    void testQueueInfoAnswered() {
        matchmakerMessageHandler.handleMatchmakerMessage(new InboundLobbyMessage<>(
                SESSION_ID, PLAYER_ID, new MatchmakerMessage.MatchmakerInfoRequest("request")));

        verify(matchmakerQueueRegistry).sendQueueInfo("request", SESSION_ID);
    }

    static class Producers {

        /// Handles each queued message right away
        @Produces
        @Singleton
        @PlayerMessageExecutor
        CallerThreadExecutorService playerMessageExecutor() {
            return new CallerThreadExecutorService();
        }
    }
}
