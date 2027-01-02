package com.faforever.server.message.client;

import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.message.client.dto.MatchmakerQueueInfo;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.faforever.server.message.client.dto.PartyMember;
import com.faforever.server.message.client.dto.VetoData;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import jakarta.inject.Inject;
import org.json.JSONException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class MessageSerializationTest {

    @Inject
    JsonMapper jsonMapper;

    private String serialize(LobbyMessage.Server message) {
        return jsonMapper.writeValueAsString(message);
    }

    private <T extends LobbyMessage.Client> T deserialize(String json, Class<T> type) {
        return jsonMapper.readValue(json, type);
    }

    // ---- Matchmaker server messages ----

    @Test
    void serializeMatchmakerInfo() throws JSONException {
        MatchmakerQueueInfo queue = new MatchmakerQueueInfo("ladder1v1",
                                                            OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC),
                                                            Duration.ofSeconds(30),
                                                            1, 12);

        String json = serialize(new MatchmakerMessage.MatchmakerInfo(null, Set.of(queue)));

        JSONAssert.assertEquals("""
                                {
                                  "command": "matchmaker_info",
                                  "queues": [
                                    {
                                      "queue_name": "ladder1v1",
                                      "pop_time": "2026-01-02T03:04:05Z",
                                      "seconds_until_pop": 30,
                                      "team_size": 1,
                                      "number_of_players": 12
                                    }
                                  ]
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeEmptyMatchmakerInfo() throws JSONException {
        String json = serialize(new MatchmakerMessage.MatchmakerInfo(null, Set.of()));

        JSONAssert.assertEquals("""
                                {"command": "matchmaker_info", "queues": []}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializePotentialMatch() throws JSONException {
        String json = serialize(new MatchmakerMessage.PotentialMatchInfo("ladder1v1", true));

        JSONAssert.assertEquals("""
                                {"command": "potential_match", "queue_name": "ladder1v1", "potential_match": true}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeMatchFound() throws JSONException {
        String json = serialize(new MatchmakerMessage.MatchmakerMatchFoundResponse("ladder1v1"));

        JSONAssert.assertEquals("""
                                {"command": "match_found", "queue_name": "ladder1v1"}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeMatchCancelled() throws JSONException {
        String json = serialize(new MatchmakerMessage.MatchmakerMatchCancelledResponse(42));

        JSONAssert.assertEquals("""
                                {"command": "match_cancelled", "game_id": 42}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeMatchCancelledWithoutGame() throws JSONException {
        String json = serialize(new MatchmakerMessage.MatchmakerMatchCancelledResponse(null));

        JSONAssert.assertEquals("""
                                {"command": "match_cancelled", "game_id": null}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeSearchInfo() throws JSONException {
        String json = serialize(new MatchmakerMessage.SearchInfo("ladder1v1", MatchmakerState.START));

        JSONAssert.assertEquals("""
                                {"command": "search_info", "queue_name": "ladder1v1", "state": "start"}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeIsReadyRequest() throws JSONException {
        String json = serialize(new MatchmakerMessage.IsReadyRequest("Ladder Game", "faf", 15, "req-1"));

        JSONAssert.assertEquals("""
                                {
                                  "command": "is_ready",
                                  "game_name": "Ladder Game",
                                  "featured_mod": "faf",
                                  "response_time_seconds": 15,
                                  "request_id": "req-1"
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- Matchmaker client messages ----

    @Test
    void deserializeGameMatchmakingRequest() {
        MatchmakerMessage.Client message = deserialize("""
                                                       {
                                                         "command": "game_matchmaking",
                                                         "request_id": "req-1",
                                                         "queue_name": "ladder1v1",
                                                         "state": "start"
                                                       }
                                                       """, MatchmakerMessage.Client.class);

        assertThat(message,
                   is(new MatchmakerMessage.GameMatchmakingRequest("req-1", "ladder1v1", MatchmakerState.START)));
        assertThat(message.command(), is(MatchmakerMessage.GameMatchmakingRequest.COMMAND));
    }

    @Test
    void deserializeGameMatchmakingStopRequest() {
        MatchmakerMessage.Client message = deserialize("""
                                                       {
                                                         "command": "game_matchmaking",
                                                         "request_id": "req-1",
                                                         "queue_name": "ladder1v1",
                                                         "state": "stop"
                                                       }
                                                       """, MatchmakerMessage.Client.class);

        assertThat(message,
                   is(new MatchmakerMessage.GameMatchmakingRequest("req-1", "ladder1v1", MatchmakerState.STOP)));
    }

    @Test
    void deserializeMatchmakerInfoRequest() {
        MatchmakerMessage.Client message = deserialize("""
                                                       {"command": "matchmaker_info", "request_id": "req-2"}
                                                       """, MatchmakerMessage.Client.class);

        assertThat(message, is(new MatchmakerMessage.MatchmakerInfoRequest("req-2")));
        assertThat(message.command(), is(MatchmakerMessage.MatchmakerInfoRequest.COMMAND));
    }

    @Test
    void deserializeIsReadyResponse() {
        MatchmakerMessage.Client message = deserialize("""
                                                       {"command": "is_ready_response", "request_id": "req-3"}
                                                       """, MatchmakerMessage.Client.class);

        assertThat(message, is(new MatchmakerMessage.IsReadyResponse("req-3")));
        assertThat(message.command(), is(MatchmakerMessage.IsReadyResponse.COMMAND));
    }

    // ---- Party server messages ----

    @Test
    void serializePartyInvite() throws JSONException {
        String json = serialize(new PartyMessage.PartyInvite(42));

        JSONAssert.assertEquals("""
                                {"command": "party_invite", "sender": 42}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializePartyKick() throws JSONException {
        String json = serialize(new PartyMessage.PartyKick());

        JSONAssert.assertEquals("""
                                {"command": "kicked_from_party"}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializePartyInfo() throws JSONException {
        String json = serialize(new PartyMessage.PartyInfo(1, List.of(new PartyMember(1, Set.of(Faction.UEF)),
                                                                      new PartyMember(2, Set.of()))));

        JSONAssert.assertEquals("""
                                {
                                  "command": "update_party",
                                  "owner": 1,
                                  "members": [
                                    {"player": 1, "factions": ["uef"]},
                                    {"player": 2, "factions": []}
                                  ]
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- Party client messages ----

    @Test
    void deserializeInviteToPartyRequest() {
        PartyMessage.Client message = deserialize("""
                                                  {"command": "invite_to_party", "request_id": "req-1", "recipient_id": 2}
                                                  """, PartyMessage.Client.class);

        assertThat(message, is(new PartyMessage.InviteToPartyRequest("req-1", 2)));
        assertThat(message.command(), is(PartyMessage.InviteToPartyRequest.COMMAND));
    }

    @Test
    void deserializeAcceptInviteToPartyRequest() {
        PartyMessage.Client message = deserialize("""
                                                  {"command": "accept_party_invite", "request_id": "req-2", "sender_id": 1}
                                                  """, PartyMessage.Client.class);

        assertThat(message, is(new PartyMessage.AcceptInviteToPartyRequest("req-2", 1)));
        assertThat(message.command(), is(PartyMessage.AcceptInviteToPartyRequest.COMMAND));
    }

    @Test
    void deserializeKickPlayerFromPartyRequest() {
        PartyMessage.Client message = deserialize("""
                                                  {"command": "kick_player_from_party", "request_id": "req-3", "kicked_player_id": 2}
                                                  """, PartyMessage.Client.class);

        assertThat(message, is(new PartyMessage.KickPlayerFromPartyRequest("req-3", 2)));
        assertThat(message.command(), is(PartyMessage.KickPlayerFromPartyRequest.COMMAND));
    }

    @Test
    void deserializeSelectPartyFactionsRequest() {
        PartyMessage.Client message = deserialize("""
                                                  {"command": "set_party_factions", "request_id": "req-4", "factions": ["uef", "seraphim"]}
                                                  """, PartyMessage.Client.class);

        assertThat(message,
                   is(new PartyMessage.SelectPartyFactionsRequest("req-4", Set.of(Faction.UEF, Faction.SERAPHIM))));
        assertThat(message.command(), is(PartyMessage.SelectPartyFactionsRequest.COMMAND));
    }

    @Test
    void deserializeSelectPartyFactionsRequestWithFactionIndexes() {
        PartyMessage.Client message = deserialize("""
                                                  {"command": "set_party_factions", "request_id": "req-4", "factions": [1, 4]}
                                                  """, PartyMessage.Client.class);

        assertThat(message,
                   is(new PartyMessage.SelectPartyFactionsRequest("req-4", Set.of(Faction.UEF, Faction.SERAPHIM))));
    }

    @Test
    void deserializeUnreadyPartyRequest() {
        PartyMessage.Client message = deserialize("""
                                                  {"command": "unready_party", "request_id": "req-5"}
                                                  """, PartyMessage.Client.class);

        assertThat(message, is(new PartyMessage.UnreadyPartyRequest("req-5")));
        assertThat(message.command(), is(PartyMessage.UnreadyPartyRequest.COMMAND));
    }

    @Test
    void deserializeLeavePartyRequest() {
        PartyMessage.Client message = deserialize("""
                                                  {"command": "leave_party", "request_id": "req-6"}
                                                  """, PartyMessage.Client.class);

        assertThat(message, is(new PartyMessage.LeavePartyRequest("req-6")));
        assertThat(message.command(), is(PartyMessage.LeavePartyRequest.COMMAND));
    }

    @Test
    void deserializeReadyPartyRequest() {
        PartyMessage.Client message = deserialize("""
                                                  {"command": "ready_party", "request_id": "req-7"}
                                                  """, PartyMessage.Client.class);

        assertThat(message, is(new PartyMessage.ReadyPartyRequest("req-7")));
        assertThat(message.command(), is(PartyMessage.ReadyPartyRequest.COMMAND));
    }

    // ---- Veto messages ----

    @Test
    void serializeVetoesChangedInfo() throws JSONException {
        String json = serialize(new VetoMessage.VetoesChangedInfo(true, List.of(new VetoData(10, 2, 3))));

        JSONAssert.assertEquals("""
                                {
                                  "command": "vetoes_changed",
                                  "forced": true,
                                  "vetoes": [
                                    {"map_pool_map_version_id": 10, "veto_tokens_applied": 2, "matchmaker_queue_map_pool_id": 3}
                                  ]
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void deserializeSetPlayerVetoesRequest() {
        VetoMessage.Client message = deserialize("""
                                                 {
                                                   "command": "set_player_vetoes",
                                                   "request_id": "req-1",
                                                   "vetoes": [
                                                     {"map_pool_map_version_id": 10, "veto_tokens_applied": 2, "matchmaker_queue_map_pool_id": 3},
                                                     {"map_pool_map_version_id": 11, "veto_tokens_applied": 1, "matchmaker_queue_map_pool_id": 3}
                                                   ]
                                                 }
                                                 """, VetoMessage.Client.class);

        assertThat(message, is(new VetoMessage.SetPlayerVetoesRequest("req-1", List.of(new VetoData(10, 2, 3),
                                                                                       new VetoData(11, 1, 3)))));
        assertThat(message.command(), is(VetoMessage.SetPlayerVetoesRequest.COMMAND));
    }

    // ---- Enum wire formats ----

    @ParameterizedTest
    @EnumSource(MatchmakerState.class)
    void matchmakerStateRoundTripsWireValue(@SkipInject MatchmakerState state) {
        String wireValue = switch (state) {
            case START -> "start";
            case STOP -> "stop";
        };

        assertThat(jsonMapper.writeValueAsString(state), is("\"" + wireValue + "\""));
        assertThat(jsonMapper.readValue("\"" + wireValue + "\"", MatchmakerState.class), is(state));
    }

    @ParameterizedTest
    @EnumSource(Faction.class)
    void factionSerializesToName(@SkipInject Faction faction) {
        assertThat(jsonMapper.writeValueAsString(faction), is("\"" + faction.faString() + "\""));
    }

    @ParameterizedTest
    @EnumSource(Faction.class)
    void factionDeserializesFromName(@SkipInject Faction faction) {
        assertThat(jsonMapper.readValue("\"" + faction.faString() + "\"", Faction.class), is(faction));
    }

    @ParameterizedTest
    @EnumSource(Faction.class)
    void factionDeserializesFromIndex(@SkipInject Faction faction) {
        assertThat(jsonMapper.readValue(String.valueOf(faction.faIndex()), Faction.class), is(faction));
    }

    @Test
    void unknownFactionDeserializesToNull() {
        assertThat(jsonMapper.<@Nullable Faction>readValue("\"unknown\"", Faction.class), nullValue());
    }
}
