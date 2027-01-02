package com.faforever.server.message.service;

import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.message.client.Faction;
import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.PartyMessage;
import com.faforever.server.message.client.VetoMessage;
import com.faforever.server.message.client.dto.MatchmakerState;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertThrows;

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class ServiceMessageSerializationTest {

    @Inject
    JsonMapper jsonMapper;

    // ---- PlayerLockRequest (outbound, read by the game service) ----

    @Test
    void serializePlayerLockAcquireRequest() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                new PlayerLockRequest("abc", 42, new PlayerLockRequest.Action.Acquire(Duration.ofSeconds(30))));

        JSONAssert.assertEquals("""
                                {
                                  "request_id": "abc",
                                  "player_id": 42,
                                  "game_type": "matchmaker",
                                  "action": {"@type": "acquire", "seconds_to_expiry": 30}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializePlayerLockReleaseRequest() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                new PlayerLockRequest("abc", 42, new PlayerLockRequest.Action.Release()));

        JSONAssert.assertEquals("""
                                {
                                  "request_id": "abc",
                                  "player_id": 42,
                                  "game_type": "matchmaker",
                                  "action": {"@type": "release"}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- PlayerLockResponse (inbound, from the game service) ----

    @Test
    void deserializePlayerLockAcceptedResponse() {
        PlayerLockResponse response = jsonMapper.readValue("""
                                                           {"request_id": "abc", "state": {"@type": "accepted"}}
                                                           """, PlayerLockResponse.class);

        assertThat(response, equalTo(new PlayerLockResponse("abc", new PlayerLockResponse.State.Accepted())));
    }

    @Test
    void deserializePlayerLockRejectedResponse() {
        PlayerLockResponse response = jsonMapper.readValue("""
                                                           {"request_id": "abc", "state": {"@type": "rejected"}}
                                                           """, PlayerLockResponse.class);

        assertThat(response, equalTo(new PlayerLockResponse("abc", new PlayerLockResponse.State.Rejected())));
    }

    @Test
    void deserializePlayerLockResponseWithUnknownStateFails() {
        assertThrows(Exception.class, () -> jsonMapper.readValue("""
                                                                 {"request_id": "abc", "state": {"@type": "pending"}}
                                                                 """, PlayerLockResponse.class));
    }

    // ---- ServiceGameRequest (outbound, read by the game service) ----

    @Test
    void serializeServiceGameRequest() throws JSONException {
        String json = jsonMapper.writeValueAsString(new ServiceGameRequest(
                "abc", "Ladder Game", "scmp_007", Map.of("Share", "ShareUntilDeath"), 2, 6, 1,
                List.of(new ServiceGameRequest.LaunchParameters(100, 1, 1, 2, Faction.UEF),
                        new ServiceGameRequest.LaunchParameters(200, 2, 2, 3, Faction.CYBRAN))));

        JSONAssert.assertEquals("""
                                {
                                  "request_id": "abc",
                                  "game_title": "Ladder Game",
                                  "map_name": "scmp_007",
                                  "game_type": "matchmaker",
                                  "game_options": {"Share": "ShareUntilDeath"},
                                  "leaderboard_id": 2,
                                  "featured_mod_id": 6,
                                  "host_id": 1,
                                  "player_launch_parameters": [
                                    {
                                      "session_id": 100,
                                      "player_id": 1,
                                      "map_position": 1,
                                      "team": 2,
                                      "faction": "uef"
                                    },
                                    {
                                      "session_id": 200,
                                      "player_id": 2,
                                      "map_position": 2,
                                      "team": 3,
                                      "faction": "cybran"
                                    }
                                  ]
                                }
                                """, json, JSONCompareMode.STRICT);
    }

    // ---- ServiceGameResponse (inbound, from the game service) ----

    @Test
    void deserializeServiceGameAcceptedResponse() {
        ServiceGameResponse response = jsonMapper.readValue("""
                                                            {"request_id": "abc", "state": {"@type": "accepted", "game_id": 7}}
                                                            """, ServiceGameResponse.class);

        assertThat(response, equalTo(new ServiceGameResponse("abc", new ServiceGameResponse.State.Accepted(7))));
    }

    @Test
    void deserializeServiceGameRejectedResponse() {
        ServiceGameResponse response = jsonMapper.readValue("""
                                                            {"request_id": "abc", "state": {"@type": "rejected"}}
                                                            """, ServiceGameResponse.class);

        assertThat(response, equalTo(new ServiceGameResponse("abc", new ServiceGameResponse.State.Rejected())));
    }

    // ---- RatingUpdate (inbound) ----

    @Test
    void deserializeRatingUpdateIgnoringUnmappedFields() {
        RatingUpdate update = jsonMapper.readValue("""
                                                   {
                                                     "game_id": 7,
                                                     "player_id": 42,
                                                     "rating_type": "ladder_1v1",
                                                     "new_rating_mean": 1600.5,
                                                     "new_rating_deviation": 90.25,
                                                     "old_rating_mean": 1500.0,
                                                     "old_rating_deviation": 100.0,
                                                     "outcome": "VICTORY"
                                                   }
                                                   """, RatingUpdate.class);

        assertThat(update, equalTo(new RatingUpdate(7, 42, "ladder_1v1", 1600.5, 90.25)));
    }

    // ---- PlayerSessionState (inbound) ----

    @Test
    void deserializeNewPlayerSessionState() {
        PlayerSessionState state = jsonMapper.readValue("""
                                                        {
                                                          "player_id": 42,
                                                          "session_id": 100,
                                                          "ip_address": "127.0.0.1",
                                                          "state": {"@type": "new", "seconds_to_expiry": 30}
                                                        }
                                                        """, PlayerSessionState.class);

        assertThat(state, equalTo(new PlayerSessionState(42, 100, "127.0.0.1",
                                                         new PlayerSessionState.State.New(Duration.ofSeconds(30)))));
    }

    @Test
    void deserializeExistingPlayerSessionState() {
        PlayerSessionState state = jsonMapper.readValue("""
                                                        {
                                                          "player_id": 42,
                                                          "session_id": 100,
                                                          "ip_address": "127.0.0.1",
                                                          "state": {"@type": "existing", "seconds_to_expiry": 30}
                                                        }
                                                        """, PlayerSessionState.class);

        assertThat(state, equalTo(new PlayerSessionState(42, 100, "127.0.0.1",
                                                         new PlayerSessionState.State.Existing(
                                                                 Duration.ofSeconds(30)))));
    }

    @Test
    void deserializeGonePlayerSessionState() {
        PlayerSessionState state = jsonMapper.readValue("""
                                                        {
                                                          "player_id": 42,
                                                          "session_id": 100,
                                                          "ip_address": "127.0.0.1",
                                                          "state": {"@type": "gone"}
                                                        }
                                                        """, PlayerSessionState.class);

        assertThat(state, equalTo(new PlayerSessionState(42, 100, "127.0.0.1", new PlayerSessionState.State.Gone())));
    }

    @Test
    void deserializePlayerSessionStateWithoutIpAddress() {
        PlayerSessionState state = jsonMapper.readValue("""
                                                        {
                                                          "player_id": 42,
                                                          "session_id": 100,
                                                          "ip_address": null,
                                                          "state": {"@type": "gone"}
                                                        }
                                                        """, PlayerSessionState.class);

        assertThat(state.ipAddress(), equalTo("unknown"));
    }

    // ---- InboundLobbyMessage (inbound) ----

    @Test
    void deserializeInboundMatchmakerMessage() {
        InboundLobbyMessage<MatchmakerMessage.Client> message = jsonMapper.readValue("""
                                                                                     {
                                                                                       "session_id": 100,
                                                                                       "player_id": 42,
                                                                                       "message": {
                                                                                         "command": "game_matchmaking",
                                                                                         "request_id": "abc",
                                                                                         "queue_name": "ladder1v1",
                                                                                         "state": "start"
                                                                                       }
                                                                                     }
                                                                                     """, new TypeReference<>() {});

        assertThat(message, equalTo(new InboundLobbyMessage<MatchmakerMessage.Client>(
                100, 42, new MatchmakerMessage.GameMatchmakingRequest("abc", "ladder1v1", MatchmakerState.START))));
    }

    @Test
    void deserializeInboundPartyMessage() {
        InboundLobbyMessage<PartyMessage.Client> message = jsonMapper.readValue("""
                                                                                {
                                                                                  "session_id": 100,
                                                                                  "player_id": 42,
                                                                                  "message": {
                                                                                    "command": "invite_to_party",
                                                                                    "request_id": "abc",
                                                                                    "recipient_id": 7
                                                                                  }
                                                                                }
                                                                                """, new TypeReference<>() {});

        assertThat(message, equalTo(new InboundLobbyMessage<PartyMessage.Client>(
                100, 42, new PartyMessage.InviteToPartyRequest("abc", 7))));
    }

    @Test
    void deserializeInboundVetoMessage() {
        InboundLobbyMessage<VetoMessage.Client> message = jsonMapper.readValue("""
                                                                               {
                                                                                 "session_id": 100,
                                                                                 "player_id": 42,
                                                                                 "message": {
                                                                                   "command": "set_player_vetoes",
                                                                                   "request_id": "abc",
                                                                                   "vetoes": []
                                                                                 }
                                                                               }
                                                                               """, new TypeReference<>() {});

        assertThat(message, equalTo(new InboundLobbyMessage<VetoMessage.Client>(
                100, 42, new VetoMessage.SetPlayerVetoesRequest("abc", List.of()))));
    }

    // ---- OutboundLobbyMessage (outbound) ----

    @Test
    void serializeOutboundLobbyMessageForSession() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                OutboundLobbyMessage.forSession(100, new MatchmakerMessage.MatchmakerMatchFoundResponse("ladder1v1")));

        JSONAssert.assertEquals("""
                                {
                                  "target": {"@type": "session", "session_id": 100},
                                  "message": {"command": "match_found", "queue_name": "ladder1v1"}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeOutboundLobbyMessageForPlayer() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                OutboundLobbyMessage.forPlayer(42, new PartyMessage.PartyInvite(7)));

        JSONAssert.assertEquals("""
                                {
                                  "target": {"@type": "player", "player_id": 42},
                                  "message": {"command": "party_invite", "sender": 7}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeOutboundLobbyMessageForAll() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                OutboundLobbyMessage.forAll(new MatchmakerMessage.MatchmakerMatchCancelledResponse(42)));

        JSONAssert.assertEquals("""
                                {
                                  "target": {"@type": "all"},
                                  "message": {"command": "match_cancelled", "game_id": 42}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- LobbySchemaDetails (outbound) ----

    @Test
    void serializeInboundLobbySchemaDetails() throws JSONException {
        ObjectNode schema = jsonMapper.createObjectNode().put("type", "object");

        String json = jsonMapper.writeValueAsString(
                new LobbySchemaDetails("game_matchmaking", LobbySchemaDetails.Direction.INBOUND, schema,
                                       "matchmaker"));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_matchmaking",
                                  "direction": "inbound",
                                  "schema": {"type": "object"},
                                  "route": "matchmaker"
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeOutboundLobbySchemaDetails() throws JSONException {
        ObjectNode schema = jsonMapper.createObjectNode().put("type", "object");

        String json = jsonMapper.writeValueAsString(
                new LobbySchemaDetails("update_party", LobbySchemaDetails.Direction.OUTBOUND, schema, "party"));

        JSONAssert.assertEquals("""
                                {
                                  "command": "update_party",
                                  "direction": "outbound",
                                  "schema": {"type": "object"},
                                  "route": "party"
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }
}
