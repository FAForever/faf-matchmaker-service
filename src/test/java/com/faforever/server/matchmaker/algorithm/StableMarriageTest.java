package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.party.Party;
import com.faforever.server.party.dto.LeaderboardRating;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/// Ported from the graph and pairing cases of the Python server's `test_matchmaker_algorithm_stable_marriage.py`;
/// its property tests run here over fixed random seeds. Every search plays as a team of its own, as in 1v1.
@QuarkusComponentTest
class StableMarriageTest {

    // More than the default newbie-min-games of 10
    private static final int EXPERIENCED = 11;

    @Inject
    StableMarriage stableMarriage;

    private static Search search(double mean, double deviation, int games) {
        return new Search(mock(Party.class), List.of(new LeaderboardRating(1, games, mean, deviation)), 0);
    }

    private static Search search(double mean, double deviation) {
        return search(mean, deviation, EXPERIENCED);
    }

    private static Team team(Search search) {
        return new Team(List.of(search));
    }

    private static List<Team> teams(Search... searches) {
        return Stream.of(searches).map(StableMarriageTest::team).toList();
    }

    private static List<Team> opponents(@Nullable List<StableMarriage.Edge> edges) {
        assertNotNull(edges);
        return edges.stream().map(StableMarriage.Edge::opponent).toList();
    }

    @FunctionalInterface
    interface GraphBuilder {
        Map<Team, List<StableMarriage.Edge>> apply(StableMarriage stableMarriage, List<Team> teams);
    }

    static Stream<Arguments> graphBuilders() {
        return Stream.of(Arguments.of("full", (GraphBuilder) StableMarriage::buildFullGraph),
                         Arguments.of("fast", (GraphBuilder) StableMarriage::buildFastGraph));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("graphBuilders")
    void testBuildMatchingGraph(@SkipInject String name, @SkipInject GraphBuilder build) {
        // For few teams the full and the fast graph are the same
        Search s1 = search(1500, 64, 20);
        Search s2 = search(1500, 63, 20);
        Search s3 = search(1600, 75, 50);

        Map<Team, List<StableMarriage.Edge>> graph = build.apply(stableMarriage, teams(s1, s2, s3));

        assertEquals(teams(s3, s2), opponents(graph.get(team(s1))));
        assertEquals(teams(s3, s1), opponents(graph.get(team(s2))));
        assertEquals(teams(s1, s2), opponents(graph.get(team(s3))));
        graph.forEach((team, edges) -> edges.forEach(
                edge -> assertEquals(stableMarriage.quality(team, edge.opponent()), edge.quality())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("graphBuilders")
    void testBuildMatchingGraphDifferentRanks(@SkipInject String name, @SkipInject GraphBuilder build) {
        Search s1 = search(1500, 64, 20);
        Search s2 = search(200, 63, 20);

        Map<Team, List<StableMarriage.Edge>> graph = build.apply(stableMarriage, teams(s1, s2));

        assertEquals(Map.of(team(s1), List.of(), team(s2), List.of()), graph);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("graphBuilders")
    void testMatchingGraphWillNotIncludeMatchesBelowThresholdQuality(@SkipInject String name,
                                                                     @SkipInject GraphBuilder build) {
        Search s1 = search(1500, 500);
        Search s2 = search(2000, 300);

        Map<Team, List<StableMarriage.Edge>> graph = build.apply(stableMarriage, teams(s1, s2));

        assertEquals(Map.of(team(s1), List.of(), team(s2), List.of()), graph);
    }

    @Test
    void testRemoveIsolated() {
        Team t1 = team(search(1500, 64, 20));
        Team t2 = team(search(1500, 63, 20));
        Team t3 = team(search(1600, 75, 50));
        Map<Team, List<StableMarriage.Edge>> graph = new LinkedHashMap<>();
        graph.put(t1, List.of(new StableMarriage.Edge(t3, stableMarriage.quality(t1, t3))));
        graph.put(t2, List.of());
        graph.put(t3, List.of(new StableMarriage.Edge(t1, stableMarriage.quality(t3, t1))));

        StableMarriage.removeIsolated(graph);

        assertEquals(Set.of(t1, t3), graph.keySet());
    }

    @Test
    void testRemoveIsolatedEveryTeam() {
        Map<Team, List<StableMarriage.Edge>> graph = new LinkedHashMap<>();
        graph.put(team(search(1500, 64, 20)), List.of());
        graph.put(team(search(1500, 63, 20)), List.of());

        StableMarriage.removeIsolated(graph);

        assertTrue(graph.isEmpty());
    }

    private static List<Team> randomTeams(Random random) {
        return IntStream.range(0, random.nextInt(0, 40))
                        .mapToObj(_ -> team(new Search(mock(Party.class), IntStream.range(0, random.nextInt(1, 3))
                                                                                   .mapToObj(_ -> new LeaderboardRating(
                                                                                           1, random.nextInt(0, 30),
                                                                                           random.nextInt(0, 2500),
                                                                                           random.nextInt(50, 500)))
                                                                                   .toList(), random.nextInt(0, 10))))
                        .toList();
    }

    static Stream<Arguments> graphBuildersAndSeeds() {
        return graphBuilders().flatMap(builder -> IntStream.rangeClosed(1, 10)
                                                           .mapToObj(seed -> Arguments.of(builder.get()[0],
                                                                                          builder.get()[1], seed)));
    }

    @ParameterizedTest(name = "{0} seed {2}")
    @MethodSource("graphBuildersAndSeeds")
    void testMatchingGraphSymmetric(@SkipInject String name, @SkipInject GraphBuilder build,
                                    @SkipInject int seed) {
        Map<Team, List<StableMarriage.Edge>> graph = build.apply(stableMarriage, randomTeams(new Random(seed)));

        graph.forEach((team, edges) -> edges.forEach(edge -> assertThat(
                graph.get(edge.opponent()), hasItem(new StableMarriage.Edge(team, edge.quality())))));
    }

    @ParameterizedTest(name = "{0} seed {2}")
    @MethodSource("graphBuildersAndSeeds")
    void testStableMarriageProducesSymmetricMatchings(@SkipInject String name, @SkipInject GraphBuilder build,
                                                      @SkipInject int seed) {
        Map<Team, List<StableMarriage.Edge>> graph = build.apply(stableMarriage, randomTeams(new Random(seed)));

        Map<Team, Team> opponents = stableMarriage.stableMarriage(graph);

        opponents.forEach((team, opponent) -> assertEquals(team, opponents.get(opponent)));
    }

    /// Each matched search's opponent.
    private Map<Search, Search> stableMarriage(Search... searches) {
        Map<Search, Search> opponents = new HashMap<>();
        stableMarriage.stableMarriage(stableMarriage.buildFullGraph(teams(searches)))
                      .forEach((team, opponent) -> opponents.put(team.searches().getFirst(),
                                                                 opponent.searches().getFirst()));
        return opponents;
    }

    @Test
    void testStableMarriage() {
        Search s1 = search(2300, 64);
        Search s2 = search(1200, 72);
        Search s3 = search(1300, 175);
        Search s4 = search(2350, 125);
        Search s5 = search(1200, 175);
        Search s6 = search(1250, 175);

        Map<Search, Search> opponents = stableMarriage(s1, s2, s3, s4, s5, s6);

        assertEquals(s4, opponents.get(s1));
        assertEquals(s5, opponents.get(s2));
        assertEquals(s6, opponents.get(s3));
    }

    @Test
    void testStableMarriageMatchesNewPlayersWithNewAndOldWithOldIfDifferentMean() {
        Search new1 = search(1500, 500, 1);
        Search new2 = search(1400, 500, 2);
        Search old1 = search(2300, 75, 100);
        Search old2 = search(2350, 75, 200);

        Map<Search, Search> opponents = stableMarriage(new1, new2, old1, old2);

        assertEquals(new2, opponents.get(new1));
        assertEquals(old2, opponents.get(old1));
    }

    @Test
    void testStableMarriageMatchesNewPlayersWithNewAndOldWithOldIfSameMean() {
        // New players with mean 1500 are matched as if they had mean 500
        Search new1 = search(1500, 500, 0);
        Search new2 = search(1500, 500, 0);
        Search old1 = search(500, 75, 100);
        Search old2 = search(500, 75, 100);

        Map<Search, Search> opponents = stableMarriage(new1, new2, old1, old2);

        assertEquals(new2, opponents.get(new1));
        assertEquals(old2, opponents.get(old1));
    }

    @Test
    void testStableMarriageBetterThanGreedy() {
        Search s1 = search(2300, 64);
        Search s2 = search(2000, 64);
        Search s3 = search(2100, 64);
        Search s4 = search(2200, 64);
        Search s5 = search(2300, 64);
        Search s6 = search(2400, 64);

        Map<Search, Search> opponents = stableMarriage(s1, s2, s3, s4, s5, s6);

        // The most balanced pairing is (s1, s6), (s2, s3), (s4, s5), but s1 comes first and gets its top choice
        assertEquals(s5, opponents.get(s1));
        assertEquals(s3, opponents.get(s2));
        assertEquals(s6, opponents.get(s4));
    }

    @Test
    void testStableMarriageUnmatch() {
        Search s1 = search(503, 64);
        Search s2 = search(504, 64);
        Search s3 = search(504, 64);
        Search s4 = search(505, 64);

        Map<Search, Search> opponents = stableMarriage(s1, s2, s3, s4);

        assertEquals(s4, opponents.get(s1));
        assertEquals(s3, opponents.get(s2));
    }

    @Test
    void testTeamThresholdIsItsLeastDemandingSearch() {
        Search demanding = search(1500, 64);
        Search waiting = new Search(mock(Party.class), List.of(new LeaderboardRating(1, EXPERIENCED, 1500, 64)), 5);

        assertEquals(stableMarriage.matchThreshold(team(waiting)),
                     stableMarriage.matchThreshold(new Team(List.of(demanding, waiting))));
    }
}
