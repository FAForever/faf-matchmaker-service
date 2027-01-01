package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.party.Party;
import com.faforever.server.party.dto.LeaderboardRating;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.in;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

/// Ported from the Python server's `test_matchmaker_algorithm_bucket_teams.py`. Its random cases run here over fixed
/// random seeds.
@QuarkusComponentTest
class BucketTeamMatchmakerTest {

    // More than the default newbie-min-games of 10
    private static final int EXPERIENCED = 11;
    private static final int RATING_PEAK = 1000;

    @Inject
    StableMarriage stableMarriage;

    private BucketTeamMatchmaker matchmaker;

    @BeforeEach
    void setUp() {
        matchmaker = new BucketTeamMatchmaker(stableMarriage, new Random(1));
    }

    private static LeaderboardRating rating(double mean, double deviation) {
        return new LeaderboardRating(1, EXPERIENCED, mean, deviation);
    }

    private static Search search(LeaderboardRating... ratings) {
        return new Search(mock(Party.class), List.of(ratings), 0);
    }

    /// A party of `players` players with the default rating of 1500 ± 500.
    private static Search party(int players) {
        return new Search(mock(Party.class), IntStream.range(0, players).mapToObj(_ -> rating(1500, 500)).toList(), 0);
    }

    private static List<Search> parties(int count, int players) {
        return IntStream.range(0, count).mapToObj(_ -> party(players)).toList();
    }

    private static List<Double> means(Team team) {
        return team.searches().stream().flatMap(search -> search.ratings().stream()).map(LeaderboardRating::mean)
                   .toList();
    }

    private static int players(List<Search> searches) {
        return searches.stream().mapToInt(Search::size).sum();
    }

    static Stream<Arguments> teamMakersAndSeeds() {
        return Stream.of("makeTeams", "makeTeamsFromSingles")
                     .flatMap(method -> IntStream.rangeClosed(1, 10).mapToObj(seed -> Arguments.of(method, seed)));
    }

    @ParameterizedTest(name = "{0} seed {1}")
    @MethodSource("teamMakersAndSeeds")
    void testMakeTeamsFromSinglePlayersHaveTheTeamSize(@SkipInject String method, @SkipInject int seed) {
        Random random = new Random(seed);
        List<Search> searches = IntStream.range(0, random.nextInt(0, 40))
                                         .mapToObj(_ -> search(rating(random.nextInt(0, 2500),
                                                                      random.nextInt(50, 500))))
                                         .toList();
        int teamSize = random.nextInt(1, 11);

        BucketTeamMatchmaker.TeamsResult result = method.equals("makeTeams") ?
                                                  matchmaker.makeTeams(searches, teamSize) :
                                                  matchmaker.makeTeamsFromSingles(searches, teamSize);

        result.teams().forEach(team -> assertEquals(teamSize, team.size()));
        assertEquals(searches.size(), players(result.withoutTeam()) + result.teams().size() * teamSize);
    }

    @Test
    void testMakeTeamsFromSinglesPutsSimilarPlayersTogetherInALargePool() {
        Random random = new Random(1);
        List<Search> searches = new ArrayList<>();
        IntStream.range(0, 40).forEach(_ -> searches.add(search(rating(random.nextDouble(950, 1050), 10))));
        IntStream.range(0, 40).forEach(_ -> searches.add(search(rating(random.nextDouble(450, 550), 10))));

        BucketTeamMatchmaker.TeamsResult result = matchmaker.makeTeamsFromSingles(searches, 2);

        assertThat(result.teams(), not(empty()));
        assertThat(result.withoutTeam(), is(empty()));
        for (Team team : result.teams()) {
            List<Double> means = means(team);
            assertThat(Math.abs(means.get(0) - means.get(1)), lessThanOrEqualTo(100.0));
        }
    }

    @Test
    void testMakeTeamsFromSinglesSpreadsSimilarPlayersOverTeamsInASmallPool() {
        Random random = new Random(1);
        for (int attempt = 0; attempt < 20; attempt++) {
            List<Search> searches = List.of(search(rating(random.nextGaussian(1000, 5), 10)),
                                            search(rating(random.nextGaussian(1000, 5), 10)),
                                            search(rating(random.nextGaussian(500, 5), 10)),
                                            search(rating(random.nextGaussian(500, 5), 10)));

            BucketTeamMatchmaker.TeamsResult result = matchmaker.makeTeamsFromSingles(searches, 2);

            assertThat(result.teams(), not(empty()));
            assertThat(result.withoutTeam(), is(empty()));
            for (Team team : result.teams()) {
                List<Double> means = means(team);
                assertThat(Math.min(means.get(0), means.get(1)), lessThan(600.0));
                assertThat(Math.max(means.get(0), means.get(1)), greaterThan(900.0));
            }
        }
    }

    private void assertMakeTeams(List<Search> searches, int teamSize, int withoutTeam, Set<Integer> withoutTeamSizes) {
        BucketTeamMatchmaker.TeamsResult result = matchmaker.makeTeams(searches, teamSize);

        result.teams().forEach(team -> assertEquals(teamSize, team.size()));
        assertEquals(withoutTeam, result.withoutTeam().size());
        assertThat(result.withoutTeam().stream().map(Search::size).toList(), everyItem(is(in(withoutTeamSizes))));
    }

    @SafeVarargs
    private static List<Search> concat(List<Search>... searches) {
        return Stream.of(searches).flatMap(List::stream).toList();
    }

    @Test
    void testMakeTeams1() {
        assertMakeTeams(concat(parties(1, 3), parties(2, 2), parties(4, 1)), 3, 2, Set.of(1));
    }

    @Test
    void testMakeTeams2() {
        assertMakeTeams(concat(parties(1, 3), parties(2, 2), parties(4, 1)), 2, 1, Set.of(3));
    }

    @Test
    void testMakeTeams3() {
        assertMakeTeams(parties(9, 1), 4, 1, Set.of(1));
    }

    @Test
    void testMakeTeams4() {
        assertMakeTeams(concat(parties(9, 1), parties(5, 2), parties(15, 3), parties(4, 4)), 4, 7, Set.of(3, 2));
    }

    @Test
    void testMakeTeams5() {
        assertMakeTeams(concat(parties(1, 3), parties(2, 2)), 4, 1, Set.of(3));
    }

    /// Distributes singles given in order of rating, and returns each team's players by their position in the order.
    private static List<List<Integer>> distribute(int players, int teamSize) {
        List<Search> searches = parties(players, 1);
        List<BucketTeamMatchmaker.RatedSearch> sorted = searches.stream()
                                                                .map(search -> new BucketTeamMatchmaker.RatedSearch(
                                                                        search, 0))
                                                                .toList();
        return BucketTeamMatchmaker.distribute(sorted, teamSize)
                                   .stream()
                                   .map(team -> team.searches().stream().map(search -> searches.indexOf(search) + 1)
                                                    .toList())
                                   .toList();
    }

    @Test
    void testDistributePairs() {
        assertEquals(List.of(List.of(1, 4), List.of(2, 3)), distribute(4, 2));
    }

    @Test
    void testDistributePairs2() {
        assertEquals(List.of(List.of(1, 7), List.of(2, 8), List.of(3, 5), List.of(4, 6)), distribute(8, 2));
    }

    @Test
    void testDistributeTriples() {
        assertEquals(List.of(List.of(1, 3, 6), List.of(2, 5, 4)), distribute(6, 3));
    }

    private void assertEveryPlayerMatched(List<Search> searches, int teamSize) {
        MatchmakerResult result = matchmaker.find(searches, teamSize, RATING_PEAK);

        assertEquals(players(searches) / 2 / teamSize, result.matches().size());
        assertThat(result.unmatched(), is(empty()));
        result.matches().forEach(match -> {
            assertEquals(teamSize, match.teamA().size());
            assertEquals(teamSize, match.teamB().size());
        });
    }

    @Test
    void testFind1v1() {
        assertEveryPlayerMatched(parties(6, 1), 1);
    }

    @Test
    void testFind2v2SingleSearches() {
        assertEveryPlayerMatched(parties(12, 1), 2);
    }

    @Test
    void testFind2v2FullPartySearches() {
        assertEveryPlayerMatched(parties(6, 2), 2);
    }

    @Test
    void testFind2v2MixedPartySizes() {
        assertEveryPlayerMatched(concat(parties(6, 2), parties(12, 1)), 2);
    }

    @Test
    void testFind2v2CountsUnmatchedSearches() {
        List<Search> searches = List.of(search(rating(500, 100)), search(rating(500, 100)),
                                        search(rating(1500, 100)), search(rating(1500, 100)),
                                        search(rating(1500, 100)), search(rating(1500, 100)),
                                        search(rating(2000, 100)));

        MatchmakerResult result = matchmaker.find(searches, 2, RATING_PEAK);

        assertEquals(1, result.matches().size());
        assertEquals(3, players(result.unmatched()));
    }
}
