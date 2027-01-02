package com.faforever.server.party;

import com.faforever.server.matchmaker.dto.Leaderboard;
import com.faforever.server.message.client.Faction;
import com.faforever.server.message.client.PartyMessage;
import com.faforever.server.message.service.InboundLobbyMessage;
import com.faforever.server.message.service.OutboundLobbyMessage;
import com.faforever.server.message.service.PlayerSessionState;
import com.faforever.server.message.service.RatingUpdate;
import com.faforever.server.party.dto.LeaderboardRating;
import com.faforever.server.party.dto.PartyMemberSetup;
import com.faforever.server.party.dto.PlayerName;
import com.faforever.server.party.event.PartyEvent;
import com.faforever.server.testutil.ManualInstantSource;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
class PartyMemberRegistryTest {

    private static final int PLAYER_ID = 1;
    private static final int OTHER_PLAYER_ID = 2;
    private static final int GAME_ID = 10;
    private static final long SESSION_ID = 0;
    private static final long OTHER_SESSION_ID = 3;
    private static final String REQUEST_ID = "request";
    private static final Leaderboard LEADERBOARD = new Leaderboard(1, "leaderboard", null);
    private static final int LEADERBOARD_MEAN = 1000;
    private static final int LEADERBOARD_DEVIATION = 100;
    private static final LeaderboardRating LEADERBOARD_RATING = new LeaderboardRating(LEADERBOARD.id(), 1,
                                                                                      LEADERBOARD_MEAN,
                                                                                     LEADERBOARD_DEVIATION);
    private static final String IP_ADDRESS = "127.0.0.1";
    private static final Duration SECONDS_TO_EXPIRY = Duration.ofSeconds(1);
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Inject
    PartyMemberRegistry partyMemberRegistry;
    @Inject
    ManualInstantSource instantSource;

    @InjectMock
    private PartyMemberRegistryRepository partyMemberRegistryRepository;
    @InjectMock
    private PartyMemberFactory partyMemberFactory;
    @InjectMock
    private Emitter<Map<String, String>> playerConnectionsRequestEmitter;
    @InjectMock
    private PartyMetrics partyMetrics;

    private final Emitter<OutboundLobbyMessage<PartyMessage.Server>> partyEmitter = mock();
    private final Event<PartyEvent> partyEvent = mock();

    /// A party member, owning its own party, that the factory creates for `playerId`.
    private Party.Player partyMember(int playerId) {
        PartyMemberSetup partyMemberSetup = new PartyMemberSetup(playerId, new PlayerName("player" + playerId, null),
                                                                 Set.of(LEADERBOARD_RATING));
        Party.Player partyMember = new Party.Player(partyMemberSetup,
                                                    new Party(partyMemberSetup, partyEmitter, partyEvent));
        when(partyMemberFactory.create(playerId)).thenReturn(partyMember);
        return partyMember;
    }

    private void updateSession(int playerId, long sessionId, PlayerSessionState.State state) {
        partyMemberRegistry.handlePlayerSessionStatus(new PlayerSessionState(playerId, sessionId, IP_ADDRESS, state));
    }

    private void sendPartyMessage(int playerId, long sessionId, PartyMessage.Client message) {
        partyMemberRegistry.handlePartyMessage(new InboundLobbyMessage<>(sessionId, playerId, message));
    }

    @Test
    void testExistingPlayersRegistered() {
        ClientProxy.unwrap(partyMemberRegistry);
        verify(playerConnectionsRequestEmitter).send(Map.of());
    }

    @Test
    void testMetricsRegistered() {
        Map<Integer, Party.Player> partyMemberMap = partyMemberRegistry.getPartyMemberMap();
        Map<Long, PartyMemberRegistry.SessionDetails> sessionMap = partyMemberRegistry.getSessionMap();

        verify(partyMetrics).registerOnlinePlayers(same(partyMemberMap));
        verify(partyMetrics).registerSessions(same(sessionMap));
    }

    @Nested
    class Unregistered {

        @Test
        void testRegisterSession() {
            Party.Player partyMember = partyMember(PLAYER_ID);

            updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.New(SECONDS_TO_EXPIRY));

            PartyMemberRegistry.SessionDetails sessionDetails = partyMemberRegistry.getSessionMap().get(SESSION_ID);
            assertNotNull(sessionDetails);
            assertEquals(NOW.plus(SECONDS_TO_EXPIRY), sessionDetails.getExpirationTime());
            assertEquals(PLAYER_ID, sessionDetails.getPlayerId());
            assertSame(partyMember, partyMemberRegistry.getPartyMemberMap().get(PLAYER_ID));
            assertTrue(partyMember.hasAnySession());
            assertEquals(LEADERBOARD_RATING, partyMember.getRating(LEADERBOARD.id()));
        }

        @Test
        void testRegisterExistingSession() {
            Party.Player partyMember = partyMember(PLAYER_ID);

            updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));

            assertTrue(partyMemberRegistry.getSessionMap().containsKey(SESSION_ID));
            assertSame(partyMember, partyMemberRegistry.getPartyMemberMap().get(PLAYER_ID));
            assertTrue(partyMember.hasAnySession());
        }

        @Test
        void testUnregisterSession() {
            updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.Gone());

            assertThat(partyMemberRegistry.getSessionMap().keySet(), hasSize(0));
            verify(partyMemberFactory, never()).destroy(any());
        }

        @Test
        void testRatingUpdateOfOfflinePlayerIsIgnored() {
            partyMemberRegistry.handleRatingUpdate(
                    new RatingUpdate(GAME_ID, PLAYER_ID, LEADERBOARD.technicalName(), 100, 10));

            assertTrue(partyMemberRegistry.getPartyMemberMap().isEmpty());
            verify(partyMemberRegistryRepository, never()).loadLeaderboardId(anyString());
        }

        @Test
        void testPartyMessageRegistersPartyMember() {
            Party.Player partyMember = partyMember(PLAYER_ID);

            sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.SelectPartyFactionsRequest(REQUEST_ID, Set.of(
                    Faction.UEF)));

            assertSame(partyMember, partyMemberRegistry.getPartyMemberMap().get(PLAYER_ID));
            assertTrue(partyMember.hasAnySession());
            assertEquals(Set.of(Faction.UEF), partyMember.getFactions());
        }
    }

    @Nested
    class Registered {

        Party.Player partyMember;

        @BeforeEach
        void setup() {
            partyMember = partyMember(PLAYER_ID);

            updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));
        }

        @Test
        void testDoubleRegistrationThrowsWhenDifferentPlayers() {
            assertThrows(IllegalStateException.class, () -> updateSession(OTHER_PLAYER_ID, SESSION_ID,
                                                                          new PlayerSessionState.State.New(
                                                                                  SECONDS_TO_EXPIRY)));
            assertThrows(IllegalStateException.class, () -> updateSession(OTHER_PLAYER_ID, SESSION_ID,
                                                                          new PlayerSessionState.State.Existing(
                                                                                  SECONDS_TO_EXPIRY)));
            assertEquals(Set.of(PLAYER_ID), partyMemberRegistry.getPartyMemberMap().keySet());
        }

        @Test
        void testDoubleRegistrationDoesNotThrowWhenSamePlayer() {
            assertDoesNotThrow(
                    () -> updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.New(SECONDS_TO_EXPIRY)));
            assertDoesNotThrow(() -> updateSession(PLAYER_ID, SESSION_ID,
                                                   new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY)));

            assertSame(partyMember, partyMemberRegistry.getPartyMemberMap().get(PLAYER_ID));
            verify(partyMemberFactory).create(PLAYER_ID);
        }

        @Test
        void testReregistrationExtendsExpiry() {
            instantSource.advance(SECONDS_TO_EXPIRY);

            updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));

            PartyMemberRegistry.SessionDetails sessionDetails = partyMemberRegistry.getSessionMap().get(SESSION_ID);
            assertNotNull(sessionDetails);
            assertEquals(instantSource.instant().plus(SECONDS_TO_EXPIRY), sessionDetails.getExpirationTime());
        }

        @Test
        void testUnregisterSession() {
            updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.Gone());

            assertFalse(partyMember.hasAnySession());
            assertFalse(partyMemberRegistry.getSessionMap().containsKey(SESSION_ID));
            assertFalse(partyMemberRegistry.getPartyMemberMap().containsKey(PLAYER_ID));
            verify(partyMemberFactory).destroy(partyMember);
        }

        @Test
        void testFirstSessionIsPrimary() {
            updateSession(PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.New(SECONDS_TO_EXPIRY));

            assertEquals(SESSION_ID, partyMember.getPrimarySessionId());
        }

        @Test
        void testRemovedPrimarySessionReplacedByRemainingSession() {
            updateSession(PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.New(SECONDS_TO_EXPIRY));

            updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.Gone());

            assertEquals(OTHER_SESSION_ID, partyMember.getPrimarySessionId());
        }

        @Test
        void testRemovedOtherSessionKeepsPrimarySession() {
            updateSession(PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.New(SECONDS_TO_EXPIRY));

            updateSession(PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.Gone());

            assertEquals(SESSION_ID, partyMember.getPrimarySessionId());
        }

        @Test
        void testSetPrimarySession() {
            updateSession(PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.New(SECONDS_TO_EXPIRY));

            partyMemberRegistry.setPrimarySession(PLAYER_ID, OTHER_SESSION_ID);

            assertEquals(OTHER_SESSION_ID, partyMember.getPrimarySessionId());
        }

        @Test
        void testUnregisterNonRegisteredSession() {
            updateSession(PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.Gone());

            assertTrue(partyMemberRegistry.getSessionMap().containsKey(SESSION_ID));
            assertTrue(partyMember.hasAnySession());
            verify(partyMemberFactory, never()).destroy(any());
        }

        @Test
        void testUnregisterSessionMultipleSessions() {
            updateSession(PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.New(SECONDS_TO_EXPIRY));

            Instant expirationTime = NOW.plus(SECONDS_TO_EXPIRY);
            PartyMemberRegistry.SessionDetails sessionDetails = partyMemberRegistry.getSessionMap().get(SESSION_ID);
            PartyMemberRegistry.SessionDetails otherSessionDetailsBefore = partyMemberRegistry.getSessionMap()
                                                                                              .get(OTHER_SESSION_ID);
            assertNotNull(sessionDetails);
            assertNotNull(otherSessionDetailsBefore);
            assertEquals(expirationTime, sessionDetails.getExpirationTime());
            assertEquals(expirationTime, otherSessionDetailsBefore.getExpirationTime());
            assertEquals(PLAYER_ID, sessionDetails.getPlayerId());
            assertEquals(PLAYER_ID, otherSessionDetailsBefore.getPlayerId());
            verify(partyMemberFactory).create(PLAYER_ID);

            updateSession(PLAYER_ID, SESSION_ID, new PlayerSessionState.State.Gone());

            PartyMemberRegistry.SessionDetails otherSessionDetailsAfter = partyMemberRegistry.getSessionMap()
                                                                                             .get(OTHER_SESSION_ID);
            assertNotNull(otherSessionDetailsAfter);
            assertEquals(expirationTime, otherSessionDetailsAfter.getExpirationTime());
            assertEquals(PLAYER_ID, otherSessionDetailsAfter.getPlayerId());
            assertFalse(partyMemberRegistry.getSessionMap().containsKey(SESSION_ID));
            assertSame(partyMember, partyMemberRegistry.getPartyMemberMap().get(PLAYER_ID));
            assertTrue(partyMember.hasAnySession());
            verify(partyMemberFactory, never()).destroy(any());

            updateSession(PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.Gone());

            assertFalse(partyMemberRegistry.getPartyMemberMap().containsKey(PLAYER_ID));
            verify(partyMemberFactory).destroy(partyMember);
        }

        @Test
        void testRatingUpdateReplacesRating() {
            double mean = 100d;
            double deviation = 10d;
            when(partyMemberRegistryRepository.loadLeaderboardId(LEADERBOARD.technicalName())).thenReturn(
                    LEADERBOARD.id());

            partyMemberRegistry.handleRatingUpdate(
                    new RatingUpdate(GAME_ID, PLAYER_ID, LEADERBOARD.technicalName(), mean, deviation));

            assertEquals(new LeaderboardRating(LEADERBOARD.id(), LEADERBOARD_RATING.totalGames() + 1, mean, deviation),
                         partyMember.getRating(LEADERBOARD.id()));
        }

        @Test
        void testRatingUpdateOnNewLeaderboardAddsRating() {
            Leaderboard otherLeaderboard = new Leaderboard(2, "other", null);
            when(partyMemberRegistryRepository.loadLeaderboardId(otherLeaderboard.technicalName())).thenReturn(
                    otherLeaderboard.id());

            partyMemberRegistry.handleRatingUpdate(
                    new RatingUpdate(GAME_ID, PLAYER_ID, otherLeaderboard.technicalName(), 100, 10));

            assertEquals(new LeaderboardRating(otherLeaderboard.id(), 1, 100, 10),
                         partyMember.getRating(otherLeaderboard.id()));
            assertEquals(LEADERBOARD_RATING, partyMember.getRating(LEADERBOARD.id()));
        }

        @Test
        void testRatingUpdateForUnknownLeaderboardIsIgnored() {
            partyMemberRegistry.handleRatingUpdate(new RatingUpdate(GAME_ID, PLAYER_ID, "unknown", 100, 10));

            assertEquals(LEADERBOARD_RATING, partyMember.getRating(LEADERBOARD.id()));
        }

        @Test
        void testRatingUpdateOfOtherPlayerIsIgnored() {
            partyMemberRegistry.handleRatingUpdate(
                    new RatingUpdate(GAME_ID, OTHER_PLAYER_ID, LEADERBOARD.technicalName(), 100, 10));

            assertEquals(LEADERBOARD_RATING, partyMember.getRating(LEADERBOARD.id()));
            verify(partyMemberRegistryRepository, never()).loadLeaderboardId(anyString());
        }

        @Test
        void testExpiredSession() {
            instantSource.advance(SECONDS_TO_EXPIRY.plusNanos(1));

            partyMemberRegistry.removeExpiredSessions();

            assertFalse(partyMember.hasAnySession());
            assertThat(partyMemberRegistry.getSessionMap().keySet(), hasSize(0));
            assertFalse(partyMemberRegistry.getPartyMemberMap().containsKey(PLAYER_ID));
            verify(partyMemberFactory).destroy(partyMember);
        }

        @Test
        void testSessionAtExpirationTimeNotExpired() {
            instantSource.advance(SECONDS_TO_EXPIRY);

            partyMemberRegistry.removeExpiredSessions();

            assertThat(partyMemberRegistry.getSessionMap().keySet(), contains(SESSION_ID));
            assertTrue(partyMember.hasAnySession());
        }

        @Test
        void testNoExpiredSession() {
            partyMemberRegistry.removeExpiredSessions();

            assertThat(partyMemberRegistry.getSessionMap().keySet(), contains(SESSION_ID));
            assertTrue(partyMember.hasAnySession());
            verify(partyMemberFactory, never()).destroy(any());
        }

        @Test
        void testSelectPartyFactions() {
            sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.SelectPartyFactionsRequest(REQUEST_ID, Set.of(
                    Faction.AEON, Faction.CYBRAN)));

            assertEquals(Set.of(Faction.AEON, Faction.CYBRAN), partyMember.getFactions());
        }

        @Test
        void testInviteToParty() {
            sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.InviteToPartyRequest(REQUEST_ID,
                                                                                         OTHER_PLAYER_ID));

            verify(partyEmitter).send(
                    OutboundLobbyMessage.forPlayer(OTHER_PLAYER_ID, new PartyMessage.PartyInvite(PLAYER_ID)));
        }

        @Test
        void testInviteToPartyFoedByRecipientIgnored() {
            when(partyMemberRegistryRepository.isPlayerFoe(PLAYER_ID, OTHER_PLAYER_ID)).thenReturn(true);

            sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.InviteToPartyRequest(REQUEST_ID,
                                                                                         OTHER_PLAYER_ID));

            verifyNoInteractions(partyEmitter);
        }

        @Test
        void testAcceptInviteToPartyWithoutInviteIgnored() {
            Party.Player otherPartyMember = partyMember(OTHER_PLAYER_ID);
            Party otherParty = otherPartyMember.getActiveParty();
            updateSession(OTHER_PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));

            sendPartyMessage(OTHER_PLAYER_ID, OTHER_SESSION_ID,
                             new PartyMessage.AcceptInviteToPartyRequest(REQUEST_ID, PLAYER_ID));

            assertSame(otherParty, otherPartyMember.getActiveParty());
            verify(partyEvent, never()).fire(any());
        }

        @Test
        void testSessionAcceptingInviteBecomesPrimary() {
            long acceptingSessionId = 4;
            Party.Player otherPartyMember = partyMember(OTHER_PLAYER_ID);
            updateSession(OTHER_PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));
            updateSession(OTHER_PLAYER_ID, acceptingSessionId,
                          new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));
            sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.InviteToPartyRequest(REQUEST_ID,
                                                                                          OTHER_PLAYER_ID));

            sendPartyMessage(OTHER_PLAYER_ID, acceptingSessionId,
                             new PartyMessage.AcceptInviteToPartyRequest(REQUEST_ID, PLAYER_ID));

            assertEquals(acceptingSessionId, otherPartyMember.getPrimarySessionId());
        }

        @Test
        void testSessionAcceptingWithoutInviteDoesNotBecomePrimary() {
            long acceptingSessionId = 4;
            Party.Player otherPartyMember = partyMember(OTHER_PLAYER_ID);
            updateSession(OTHER_PLAYER_ID, OTHER_SESSION_ID, new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));

            sendPartyMessage(OTHER_PLAYER_ID, acceptingSessionId,
                             new PartyMessage.AcceptInviteToPartyRequest(REQUEST_ID, PLAYER_ID));

            assertEquals(OTHER_SESSION_ID, otherPartyMember.getPrimarySessionId());
        }

        @Test
        void testAcceptInviteFromOfflinePlayerIgnored() {
            Party party = partyMember.getActiveParty();

            sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.AcceptInviteToPartyRequest(REQUEST_ID,
                                                                                               OTHER_PLAYER_ID));

            assertSame(party, partyMember.getActiveParty());
            verify(partyEvent, never()).fire(any());
        }

        @Nested
        class InParty {

            Party.Player otherPartyMember;
            Party party;
            Party otherParty;

            @BeforeEach
            void setup() {
                otherPartyMember = partyMember(OTHER_PLAYER_ID);
                party = partyMember.getActiveParty();
                otherParty = otherPartyMember.getActiveParty();
                updateSession(OTHER_PLAYER_ID, OTHER_SESSION_ID,
                              new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));

                sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.InviteToPartyRequest(REQUEST_ID,
                                                                                             OTHER_PLAYER_ID));
                sendPartyMessage(OTHER_PLAYER_ID, OTHER_SESSION_ID,
                                 new PartyMessage.AcceptInviteToPartyRequest(REQUEST_ID, PLAYER_ID));
            }

            @Test
            void testAcceptedInviteJoinsParty() {
                assertSame(party, otherPartyMember.getActiveParty());
                verify(partyEvent).fire(new PartyEvent.AddMember(party, OTHER_PLAYER_ID));
            }

            @Test
            void testAcceptInviteAgainIgnored() {
                sendPartyMessage(OTHER_PLAYER_ID, OTHER_SESSION_ID,
                                 new PartyMessage.AcceptInviteToPartyRequest(REQUEST_ID, PLAYER_ID));

                assertSame(party, otherPartyMember.getActiveParty());
                verify(partyEvent).fire(new PartyEvent.AddMember(party, OTHER_PLAYER_ID));
            }

            @Test
            void testInviteFromNonOwnerIgnored() {
                sendPartyMessage(OTHER_PLAYER_ID, OTHER_SESSION_ID,
                                 new PartyMessage.InviteToPartyRequest(REQUEST_ID, 3));

                verify(partyEmitter, never()).send(
                        OutboundLobbyMessage.forPlayer(3, new PartyMessage.PartyInvite(PLAYER_ID)));
                verify(partyMemberRegistryRepository, never()).isPlayerFoe(OTHER_PLAYER_ID, 3);
            }

            @Test
            void testLeaveParty() {
                sendPartyMessage(OTHER_PLAYER_ID, OTHER_SESSION_ID, new PartyMessage.LeavePartyRequest(REQUEST_ID));

                assertSame(otherParty, otherPartyMember.getActiveParty());
                verify(partyEvent).fire(new PartyEvent.RemoveMember(party, OTHER_PLAYER_ID));
            }

            @Test
            void testOwnerLeavingOwnPartyIgnored() {
                sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.LeavePartyRequest(REQUEST_ID));

                assertSame(party, partyMember.getActiveParty());
                assertSame(party, otherPartyMember.getActiveParty());
                verify(partyEvent, never()).fire(new PartyEvent.RemoveMember(party, OTHER_PLAYER_ID));
            }

            @Test
            void testKickPlayerFromParty() {
                sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.KickPlayerFromPartyRequest(REQUEST_ID,
                                                                                                   OTHER_PLAYER_ID));

                assertSame(otherParty, otherPartyMember.getActiveParty());
                verify(partyEvent).fire(new PartyEvent.RemoveMember(party, OTHER_PLAYER_ID));
            }

            @Test
            void testKickFromNonOwnerIgnored() {
                sendPartyMessage(OTHER_PLAYER_ID, OTHER_SESSION_ID,
                                 new PartyMessage.KickPlayerFromPartyRequest(REQUEST_ID, PLAYER_ID));

                assertSame(party, partyMember.getActiveParty());
                assertSame(party, otherPartyMember.getActiveParty());
                verify(partyEvent, never()).fire(any(PartyEvent.RemoveMember.class));
            }

            @Test
            void testKickOfflinePlayerIgnored() {
                sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.KickPlayerFromPartyRequest(REQUEST_ID, 3));

                assertSame(party, otherPartyMember.getActiveParty());
                verify(partyEvent, never()).fire(any(PartyEvent.RemoveMember.class));
            }

            @Test
            void testKickPlayerInOtherPartyIgnored() {
                int thirdPlayerId = 3;
                Party.Player thirdPartyMember = partyMember(thirdPlayerId);
                Party thirdParty = thirdPartyMember.getActiveParty();
                updateSession(thirdPlayerId, 4, new PlayerSessionState.State.Existing(SECONDS_TO_EXPIRY));

                sendPartyMessage(PLAYER_ID, SESSION_ID, new PartyMessage.KickPlayerFromPartyRequest(REQUEST_ID,
                                                                                                   thirdPlayerId));

                assertSame(thirdParty, thirdPartyMember.getActiveParty());
                verify(partyEvent, never()).fire(any(PartyEvent.RemoveMember.class));
            }
        }
    }

    static class InstantSourceProducer {
        @Produces
        @Singleton
        ManualInstantSource instantSource() {
            return new ManualInstantSource(NOW);
        }
    }
}
