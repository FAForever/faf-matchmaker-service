package com.faforever.server.message.utility;

import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.message.client.Faction;
import com.faforever.server.message.client.LobbyMessage;
import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.PartyMessage;
import com.faforever.server.message.client.VetoMessage;
import com.faforever.server.message.client.dto.MatchmakerQueueInfo;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.faforever.server.message.client.dto.PartyMember;
import com.faforever.server.message.client.dto.VetoData;
import com.faforever.server.message.service.LobbySchemaDetails;
import com.faforever.server.message.service.LobbySchemaDetails.Direction;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.FieldSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class LobbySchemaRegistrarTest {

    private static final SchemaRegistry SCHEMA_REGISTRY = SchemaRegistry.withDefaultDialect(
            SpecificationVersion.DRAFT_2020_12);

    private static final String MATCHMAKER = "matchmaker";
    private static final String PARTY = "party";
    private static final String VETO = "veto";

    @Inject
    LobbySchemaRegistrar lobbySchemaRegistrar;
    @Inject
    JsonMapper jsonMapper;

    @BeforeEach
    void setup() {
        lobbySchemaRegistrar.registerSchemasAndSendSchemas();
    }

    @Test
    void testRegisteredSchemas() {
        Set<String> registered = lobbySchemaRegistrar.getLobbySchemaDetails()
                                                     .stream()
                                                     .map(details -> key(details.direction(), details.route(),
                                                                         details.command()))
                                                     .collect(Collectors.toSet());

        assertEquals(Set.of(key(Direction.INBOUND, MATCHMAKER, "game_matchmaking"),
                            key(Direction.INBOUND, MATCHMAKER, "matchmaker_info"),
                            key(Direction.INBOUND, MATCHMAKER, "is_ready_response"),
                            key(Direction.OUTBOUND, MATCHMAKER, "is_ready"),
                            key(Direction.OUTBOUND, MATCHMAKER, "search_info"),
                            key(Direction.OUTBOUND, MATCHMAKER, "match_found"),
                            key(Direction.OUTBOUND, MATCHMAKER, "potential_match"),
                            key(Direction.OUTBOUND, MATCHMAKER, "match_cancelled"),
                            key(Direction.OUTBOUND, MATCHMAKER, "matchmaker_info"),
                            key(Direction.INBOUND, PARTY, "invite_to_party"),
                            key(Direction.INBOUND, PARTY, "accept_party_invite"),
                            key(Direction.INBOUND, PARTY, "kick_player_from_party"),
                            key(Direction.INBOUND, PARTY, "set_party_factions"),
                            key(Direction.INBOUND, PARTY, "ready_party"),
                            key(Direction.INBOUND, PARTY, "unready_party"),
                            key(Direction.INBOUND, PARTY, "leave_party"),
                            key(Direction.OUTBOUND, PARTY, "kicked_from_party"),
                            key(Direction.OUTBOUND, PARTY, "party_invite"),
                            key(Direction.OUTBOUND, PARTY, "update_party"),
                            key(Direction.INBOUND, VETO, "set_player_vetoes"),
                            key(Direction.OUTBOUND, VETO, "vetoes_changed")), registered);
    }

    // ---- Inbound: game_matchmaking ----

    @ParameterizedTest
    @EnumSource(MatchmakerState.class)
    void testGameMatchmakingIsValid(@SkipInject MatchmakerState state) {
        assertValid(Direction.INBOUND, MATCHMAKER, "game_matchmaking", """
                {"command": "game_matchmaking", "request_id": "req-1", "queue_name": "ladder1v1", "state": "%s"}
                """.formatted(state.name().toLowerCase()));
    }

    @Test
    void testGameMatchmakingWithUnknownStateIsInvalid() {
        assertInvalid(Direction.INBOUND, MATCHMAKER, "game_matchmaking", """
                {"command": "game_matchmaking", "request_id": "req-1", "queue_name": "ladder1v1", "state": "pause"}
                """);
    }

    @Test
    void testGameMatchmakingWithoutQueueNameIsInvalid() {
        assertInvalid(Direction.INBOUND, MATCHMAKER, "game_matchmaking", """
                {"command": "game_matchmaking", "request_id": "req-1", "state": "start"}
                """);
    }

    @Test
    void testGameMatchmakingWithoutStateIsInvalid() {
        assertInvalid(Direction.INBOUND, MATCHMAKER, "game_matchmaking", """
                {"command": "game_matchmaking", "request_id": "req-1", "queue_name": "ladder1v1"}
                """);
    }

    @Test
    void testGameMatchmakingWithCamelCasePropertyIsInvalid() {
        assertInvalid(Direction.INBOUND, MATCHMAKER, "game_matchmaking", """
                {"command": "game_matchmaking", "requestId": "req-1", "queue_name": "ladder1v1", "state": "start"}
                """);
    }

    // ---- Inbound: matchmaker_info and is_ready_response ----

    @Test
    void testMatchmakerInfoRequestIsValid() {
        assertValid(Direction.INBOUND, MATCHMAKER, "matchmaker_info", """
                {"command": "matchmaker_info", "request_id": "req-1"}
                """);
    }

    @Test
    void testIsReadyResponseIsValid() {
        assertValid(Direction.INBOUND, MATCHMAKER, "is_ready_response", """
                {"command": "is_ready_response", "request_id": "req-1"}
                """);
    }

    @Test
    void testIsReadyResponseWithoutRequestIdIsInvalid() {
        assertInvalid(Direction.INBOUND, MATCHMAKER, "is_ready_response", """
                {"command": "is_ready_response"}
                """);
    }

    @Test
    void testIsReadyResponseWithWrongCommandIsInvalid() {
        assertInvalid(Direction.INBOUND, MATCHMAKER, "is_ready_response", """
                {"command": "matchmaker_info", "request_id": "req-1"}
                """);
    }

    // ---- Inbound: party requests ----

    @Test
    void testInviteToPartyIsValid() {
        assertValid(Direction.INBOUND, PARTY, "invite_to_party", """
                {"command": "invite_to_party", "request_id": "req-1", "recipient_id": 2}
                """);
    }

    @Test
    void testInviteToPartyWithStringRecipientIdIsInvalid() {
        assertInvalid(Direction.INBOUND, PARTY, "invite_to_party", """
                {"command": "invite_to_party", "request_id": "req-1", "recipient_id": "2"}
                """);
    }

    @Test
    void testInviteToPartyWithoutRecipientIdIsInvalid() {
        assertInvalid(Direction.INBOUND, PARTY, "invite_to_party", """
                {"command": "invite_to_party", "request_id": "req-1"}
                """);
    }

    @Test
    void testAcceptPartyInviteIsValid() {
        assertValid(Direction.INBOUND, PARTY, "accept_party_invite", """
                {"command": "accept_party_invite", "request_id": "req-1", "sender_id": 1}
                """);
    }

    @Test
    void testAcceptPartyInviteWithRecipientIdInsteadOfSenderIdIsInvalid() {
        assertInvalid(Direction.INBOUND, PARTY, "accept_party_invite", """
                {"command": "accept_party_invite", "request_id": "req-1", "recipient_id": 1}
                """);
    }

    @Test
    void testKickPlayerFromPartyIsValid() {
        assertValid(Direction.INBOUND, PARTY, "kick_player_from_party", """
                {"command": "kick_player_from_party", "request_id": "req-1", "kicked_player_id": 2}
                """);
    }

    @Test
    void testKickPlayerFromPartyWithoutKickedPlayerIdIsInvalid() {
        assertInvalid(Direction.INBOUND, PARTY, "kick_player_from_party", """
                {"command": "kick_player_from_party", "request_id": "req-1"}
                """);
    }

    @ParameterizedTest
    @EnumSource(Faction.class)
    void testSetPartyFactionsIsValid(@SkipInject Faction faction) {
        assertValid(Direction.INBOUND, PARTY, "set_party_factions", """
                {"command": "set_party_factions", "request_id": "req-1", "factions": ["%s"]}
                """.formatted(faction.faString()));
    }

    @Test
    void testSetPartyFactionsWithNoFactionsIsValid() {
        assertValid(Direction.INBOUND, PARTY, "set_party_factions", """
                {"command": "set_party_factions", "request_id": "req-1", "factions": []}
                """);
    }

    @Test
    void testSetPartyFactionsWithoutFactionsIsInvalid() {
        assertInvalid(Direction.INBOUND, PARTY, "set_party_factions", """
                {"command": "set_party_factions", "request_id": "req-1"}
                """);
    }

    @Test
    void testSetPartyFactionsWithSingleFactionIsInvalid() {
        assertInvalid(Direction.INBOUND, PARTY, "set_party_factions", """
                {"command": "set_party_factions", "request_id": "req-1", "factions": "uef"}
                """);
    }

    private static final List<String> REQUEST_ID_ONLY_PARTY_COMMANDS = List.of("ready_party", "unready_party",
                                                                               "leave_party");

    @ParameterizedTest
    @FieldSource("REQUEST_ID_ONLY_PARTY_COMMANDS")
    void testRequestIdOnlyPartyCommandIsValid(@SkipInject String command) {
        assertValid(Direction.INBOUND, PARTY, command, """
                {"command": "%s", "request_id": "req-1"}
                """.formatted(command));
    }

    @ParameterizedTest
    @FieldSource("REQUEST_ID_ONLY_PARTY_COMMANDS")
    void testRequestIdOnlyPartyCommandWithoutRequestIdIsInvalid(@SkipInject String command) {
        assertInvalid(Direction.INBOUND, PARTY, command, """
                {"command": "%s"}
                """.formatted(command));
    }

    @ParameterizedTest
    @FieldSource("REQUEST_ID_ONLY_PARTY_COMMANDS")
    void testRequestIdOnlyPartyCommandWithUnknownPropertyIsInvalid(@SkipInject String command) {
        assertInvalid(Direction.INBOUND, PARTY, command, """
                {"command": "%s", "request_id": "req-1", "player_id": 1}
                """.formatted(command));
    }

    // ---- Inbound: set_player_vetoes ----

    @Test
    void testSetPlayerVetoesIsValid() {
        assertValid(Direction.INBOUND, VETO, "set_player_vetoes", """
                {
                  "command": "set_player_vetoes",
                  "request_id": "req-1",
                  "vetoes": [{"map_pool_map_version_id": 10, "veto_tokens_applied": 2, "matchmaker_queue_map_pool_id": 3}]
                }
                """);
    }

    @Test
    void testSetPlayerVetoesWithNoVetoesIsValid() {
        assertValid(Direction.INBOUND, VETO, "set_player_vetoes", """
                {"command": "set_player_vetoes", "request_id": "req-1", "vetoes": []}
                """);
    }

    @Test
    void testSetPlayerVetoesWithIncompleteVetoIsInvalid() {
        assertInvalid(Direction.INBOUND, VETO, "set_player_vetoes", """
                {
                  "command": "set_player_vetoes",
                  "request_id": "req-1",
                  "vetoes": [{"map_pool_map_version_id": 10, "veto_tokens_applied": 2}]
                }
                """);
    }

    @Test
    void testSetPlayerVetoesWithUnknownVetoPropertyIsInvalid() {
        assertInvalid(Direction.INBOUND, VETO, "set_player_vetoes", """
                {
                  "command": "set_player_vetoes",
                  "request_id": "req-1",
                  "vetoes": [{"map_pool_map_version_id": 10, "veto_tokens_applied": 2, "matchmaker_queue_map_pool_id": 3,
                              "map_id": 1}]
                }
                """);
    }

    // ---- Outbound: hand-written JSON ----

    @Test
    void testMatchmakerInfoWithoutQueuesIsInvalid() {
        assertInvalid(Direction.OUTBOUND, MATCHMAKER, "matchmaker_info", """
                {"command": "matchmaker_info"}
                """);
    }

    @Test
    void testMatchmakerInfoWithNonDateTimePopTimeIsInvalid() {
        assertInvalid(Direction.OUTBOUND, MATCHMAKER, "matchmaker_info", """
                {
                  "command": "matchmaker_info",
                  "queues": [
                    {"queue_name": "ladder1v1", "pop_time": 1767323045, "seconds_until_pop": 30.5, "team_size": 1,
                     "number_of_players": 12}
                  ]
                }
                """);
    }

    @Test
    void testUpdatePartyWithPlayerIdInsteadOfPlayerIsInvalid() {
        assertInvalid(Direction.OUTBOUND, PARTY, "update_party", """
                {"command": "update_party", "owner": 1, "members": [{"player_id": 1, "factions": []}]}
                """);
    }

    @Test
    void testPartyInviteWithSenderIdInsteadOfSenderIsInvalid() {
        assertInvalid(Direction.OUTBOUND, PARTY, "party_invite", """
                {"command": "party_invite", "sender_id": 1}
                """);
    }

    @Test
    void testMatchCancelledWithUnknownPropertyIsInvalid() {
        assertInvalid(Direction.OUTBOUND, MATCHMAKER, "match_cancelled", """
                {"command": "match_cancelled", "queue_name": "ladder1v1"}
                """);
    }

    // ---- Outbound: the application's own messages, serialized with its JsonMapper ----

    /// A server message with the route and command it is published under.
    private record OutboundCase(
            String route,
            String command,
            LobbyMessage.Server message
    ) {}

    private static final List<OutboundCase> OUTBOUND_MESSAGES = List.of(
            new OutboundCase(MATCHMAKER, "matchmaker_info", new MatchmakerMessage.MatchmakerInfo(null, Set.of(
                    new MatchmakerQueueInfo("ladder1v1", OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC),
                                            Duration.ofSeconds(30),
                                            1, 12)))),
            new OutboundCase(MATCHMAKER, "matchmaker_info", new MatchmakerMessage.MatchmakerInfo(null, Set.of())),
            new OutboundCase(MATCHMAKER, "match_found", new MatchmakerMessage.MatchmakerMatchFoundResponse("ladder1v1")),
            new OutboundCase(MATCHMAKER, "potential_match",
                             new MatchmakerMessage.PotentialMatchInfo("ladder1v1", false)),
            new OutboundCase(MATCHMAKER, "match_cancelled", new MatchmakerMessage.MatchmakerMatchCancelledResponse(42)),
            new OutboundCase(MATCHMAKER, "match_cancelled",
                             new MatchmakerMessage.MatchmakerMatchCancelledResponse(null)),
            new OutboundCase(MATCHMAKER, "search_info",
                             new MatchmakerMessage.SearchInfo("ladder1v1", MatchmakerState.START)),
            new OutboundCase(MATCHMAKER, "search_info",
                             new MatchmakerMessage.SearchInfo("ladder1v1", MatchmakerState.STOP)),
            new OutboundCase(MATCHMAKER, "is_ready", new MatchmakerMessage.IsReadyRequest("Ladder Game", "faf", 15,
                                                                                         "req-1")),
            new OutboundCase(PARTY, "party_invite", new PartyMessage.PartyInvite(1)),
            new OutboundCase(PARTY, "kicked_from_party", new PartyMessage.PartyKick()),
            new OutboundCase(PARTY, "update_party", new PartyMessage.PartyInfo(1, List.of(
                    new PartyMember(1, Set.of(Faction.UEF, Faction.SERAPHIM)), new PartyMember(2, Set.of())))),
            new OutboundCase(VETO, "vetoes_changed",
                             new VetoMessage.VetoesChangedInfo(true, List.of(new VetoData(10, 2, 3)))),
            new OutboundCase(VETO, "vetoes_changed", new VetoMessage.VetoesChangedInfo(false, List.of())));

    @ParameterizedTest
    @FieldSource("OUTBOUND_MESSAGES")
    void testSerializedOutboundMessageMatchesSchema(@SkipInject OutboundCase outboundCase) {
        assertValid(Direction.OUTBOUND, outboundCase.route(), outboundCase.command(),
                    jsonMapper.writeValueAsString(outboundCase.message()));
    }

    private void assertValid(Direction direction, String route, String command, String json) {
        Schema schema = getSchema(direction, route, command);

        List<Error> errors = schema.validate(json, InputFormat.JSON);

        assertTrue(errors.isEmpty(), () -> "Schema validation failed: " + errors + "\nSchema: " + schema);
    }

    private void assertInvalid(Direction direction, String route, String command, String json) {
        Schema schema = getSchema(direction, route, command);

        List<Error> errors = schema.validate(json, InputFormat.JSON);

        assertFalse(errors.isEmpty(), () -> "Schema validation unexpectedly passed\nSchema: " + schema);
    }

    private Schema getSchema(Direction direction, String route, String command) {
        LobbySchemaDetails schemaDetails = lobbySchemaRegistrar.getLobbySchemaDetails()
                                                               .stream()
                                                               .filter(details -> details.direction() == direction)
                                                               .filter(details -> details.route().equals(route))
                                                               .filter(details -> details.command().equals(command))
                                                               .findFirst()
                                                               .orElseThrow(() -> new AssertionError(
                                                                       "No schema registered for " +
                                                                       key(direction, route, command)));
        return SCHEMA_REGISTRY.getSchema(schemaDetails.schema());
    }

    private static String key(Direction direction, String route, String command) {
        return direction + "/" + route + "/" + command;
    }
}
