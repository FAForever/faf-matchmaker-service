package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.party.Party;
import com.faforever.server.party.dto.LeaderboardRating;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import io.quarkus.test.component.TestConfigProperty;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/// Ported from the Python server's `test_matchmaker_algorithm_team_matchmaker.py`; its property tests run here
/// over fixed random seeds.
@QuarkusComponentTest
class TeamMatchmakerTest {

    // The MatchmakerProperties defaults
    private static final double MINIMUM_GAME_QUALITY = 0.4;
    private static final double TIME_BONUS = 0.01;
    private static final double MAXIMUM_TIME_BONUS = 0.2;
    private static final double NEWBIE_TIME_BONUS = 0.25;
    private static final double MAXIMUM_NEWBIE_TIME_BONUS = 3.0;
    private static final double MINORITY_BONUS = 1.0;
    private static final int EXPERIENCED = 11; // more than the default newbie-min-games of 10
    private static final int RATING_PEAK = 1000;

    @Inject
    TeamMatchmaker matchmaker;

    private static LeaderboardRating rating(double displayedRating, int games) {
        return new LeaderboardRating(1, games, displayedRating + 300, 100);
    }

    private static Search single(double displayedRating) {
        return new Search(mock(Party.class), List.of(rating(displayedRating, EXPERIENCED)), 0);
    }

    private static List<Search> singles(double... displayedRatings) {
        return new ArrayList<>(Arrays.stream(displayedRatings).mapToObj(TeamMatchmakerTest::single).toList());
    }

    /// Like the Python `CombinedSearch` of searches popped off the end of the list: one party of their players.
    private static Search party(List<Search> searches, int count) {
        List<LeaderboardRating> ratings = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ratings.addAll(searches.removeLast().ratings());
        }
        return new Search(mock(Party.class), ratings, 0);
    }

    private static Team team(Search... searches) {
        return new Team(List.of(searches));
    }

    private static Set<Search> searchesOf(Team team) {
        return new HashSet<>(team.searches());
    }

    @Test
    void testFindWithoutSearches() {
        MatchmakerResult result = matchmaker.find(List.of(), 4, RATING_PEAK);

        assertThat(result.matches(), is(empty()));
        assertThat(result.unmatched(), is(empty()));
    }

    @Test
    void testTeamMatchmakerAlgorithm() {
        List<Search> s = singles(1251, 1116, 1038, 1332, 1271, 1142, 1045, 1347, 1359, 1348, 1227, 1118, 1058, 1338,
                                 1271, 1137, 1025);
        Search c1 = party(s, 2);
        Search c2 = party(s, 2);
        Search c3 = party(s, 2);
        Search c4 = party(s, 3);
        List<Search> searches = new ArrayList<>(s);
        searches.addAll(List.of(c1, c2, c3, c4));

        MatchmakerResult result = matchmaker.find(searches, 4, RATING_PEAK);

        List<Match> matches = result.matches();
        assertEquals(2, matches.size());
        assertEquals(Set.of(c4, s.get(4)), searchesOf(matches.get(0).teamA()));
        assertEquals(Set.of(c2, s.get(0), s.get(3)), searchesOf(matches.get(0).teamB()));
        assertEquals(Set.of(c1, s.get(2), s.get(5)), searchesOf(matches.get(1).teamA()));
        assertEquals(Set.of(c3, s.get(1), s.get(6)), searchesOf(matches.get(1).teamB()));
        assertThat(result.unmatched(), containsInAnyOrder(s.get(7)));
        for (Match match : matches) {
            assertThat(matchmaker.assignGameQuality(match, 4, RATING_PEAK).quality(),
                       greaterThan(MINIMUM_GAME_QUALITY));
        }
    }

    @Test
    void testTeamMatchmakerAlgorithm2() {
        List<Search> s = singles(227, 1531, 1628, 1722, 1415, 1146, 937, 1028, 1315, 1236, 1125, 1252, 1185, 1333, 1263,
                                 1184, 1037);
        Search c1 = party(s, 2);
        Search c2 = party(s, 2);
        Search c3 = party(s, 2);
        Search c4 = party(s, 3);
        List<Search> searches = new ArrayList<>(s);
        searches.addAll(List.of(c1, c2, c3, c4));

        MatchmakerResult result = matchmaker.find(searches, 4, RATING_PEAK);

        List<Match> matches = result.matches();
        assertEquals(1, matches.size());
        assertEquals(Set.of(c4, s.get(4)), searchesOf(matches.getFirst().teamA()));
        assertEquals(Set.of(c2, c3), searchesOf(matches.getFirst().teamB()));
        assertThat(result.unmatched(),
                   containsInAnyOrder(s.get(0), s.get(1), s.get(2), s.get(3), s.get(5), s.get(6), s.get(7), c1));
        assertThat(matchmaker.assignGameQuality(matches.getFirst(), 4, RATING_PEAK).quality(),
                   greaterThan(MINIMUM_GAME_QUALITY));
    }

    @Test
    void testUnmatchedSearchesAreSortedByRating() {
        List<Search> s = singles(1500, 200, 900);

        MatchmakerResult result = matchmaker.find(s, 2, RATING_PEAK);

        assertThat(result.matches(), is(empty()));
        assertEquals(List.of(s.get(1), s.get(2), s.get(0)), result.unmatched());
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    void testMakeEvenTeams(@SkipInject long seed) {
        Random random = new Random(seed);
        for (int attempt = 0; attempt < 100; attempt++) {
            int teamSize = random.nextInt(1, 5);
            List<Search> searches = new ArrayList<>();
            int players = 0;
            while (players < teamSize * 2) {
                int size = random.nextInt(1, Math.min(teamSize, teamSize * 2 - players) + 1);
                searches.add(new Search(mock(Party.class), IntStream.range(0, size)
                                                                    .mapToObj(_ -> rating(random.nextInt(-500, 2500),
                                                                                          EXPERIENCED))
                                                                    .toList(), 0));
                players += size;
            }

            Optional<Match> match = matchmaker.makeTeams(searches, teamSize);

            match.ifPresent(teams -> {
                assertEquals(teamSize, teams.teamA().size());
                assertEquals(teamSize, teams.teamB().size());
            });
        }
    }

    @Test
    void testMakeFairTeams() {
        List<Search> s = singles(925, 1084, 1015, 1094, 1718, 1526, 1637, 1403);

        Match match = matchmaker.makeTeams(s, 4).orElseThrow();

        assertEquals(Set.of(s.get(1), s.get(2), s.get(4), s.get(7)), searchesOf(match.teamA()));
        assertEquals(Set.of(s.get(0), s.get(3), s.get(5), s.get(6)), searchesOf(match.teamB()));
        assertThat(Math.abs(match.teamA().cumulativeRating() - match.teamB().cumulativeRating()), lessThan(50.0));
    }

    @Test
    void testMakeFairTeams2() {
        List<Search> s = singles(1310, 620, 1230, 1070, 1180, 1090, 800, 1060);
        Search c1 = party(s, 2);
        Search c2 = party(s, 2);
        s.addAll(List.of(c1, c2));

        Match match = matchmaker.makeTeams(s, 4).orElseThrow();

        assertEquals(Set.of(c2, s.get(0), s.get(1)), searchesOf(match.teamA()));
        assertEquals(Set.of(c1, s.get(2), s.get(3)), searchesOf(match.teamB()));
        assertThat(Math.abs(match.teamA().cumulativeRating() - match.teamB().cumulativeRating()), lessThan(50.0));
    }

    @Test
    void testMakeTeamsWithNegativeRatedPlayers() {
        List<Search> s = singles(625, -184, -15, 94, 403, 526, 637, -218);
        Search c1 = party(s, 2);
        s.add(c1);

        Match match = matchmaker.makeTeams(s, 4).orElseThrow();

        assertEquals(Set.of(s.get(0), s.get(1), s.get(3), s.get(4)), searchesOf(match.teamA()));
        assertEquals(Set.of(s.get(2), s.get(5), s.get(6)), searchesOf(match.teamB()));
        assertThat(Math.abs(match.teamA().cumulativeRating() - match.teamB().cumulativeRating()), lessThan(50.0));
    }

    @Test
    void testMakeTeamsWithFullSizedSearch() {
        List<Search> s = singles(925, 1084, 1015, 1094, 1403, 1526, 1637, 1718);
        Search c1 = party(s, 4);
        s.add(c1);

        Match match = matchmaker.makeTeams(s, 4).orElseThrow();

        assertEquals(Set.of(c1), searchesOf(match.teamA()));
        assertEquals(Set.of(s.get(0), s.get(1), s.get(2), s.get(3)), searchesOf(match.teamB()));
    }

    @Test
    void testMakeTeamsWithAlmostFullSizedSearch() {
        List<Search> s = singles(1415, 125, 1294, 584, 1303, 1526, 1237, 1218);
        Search c1 = party(s, 3);
        s.add(c1);

        Match match = matchmaker.makeTeams(s, 4).orElseThrow();

        assertEquals(Set.of(c1, s.get(3)), searchesOf(match.teamA()));
        assertEquals(Set.of(s.get(0), s.get(1), s.get(2), s.get(4)), searchesOf(match.teamB()));
    }

    @Test
    void testMakeTeamsFor2v2DoesNotUseTheSearchAsItsOwnFiller() {
        List<Search> s = singles(1000, 1100, 1200, 1300);

        Match match = matchmaker.makeTeams(s, 2).orElseThrow();

        assertEquals(2, match.teamA().size());
        assertEquals(2, match.teamB().size());
    }

    @Test
    void testIgnoreImpossibleTeamSplits() {
        List<Search> s = singles(1415, 1250, 1294, 1584, 1303, 1526, 1237, 1218);
        Search c1 = party(s, 3);
        Search c2 = party(s, 3);
        Search c3 = party(s, 2);
        List<Search> searches = List.of(c1, c2, c3);

        MatchmakerResult result = matchmaker.find(searches, 4, RATING_PEAK);

        assertThat(result.matches(), is(empty()));
        assertEquals(Set.copyOf(searches), Set.copyOf(result.unmatched()));
    }

    @Test
    @TestConfigProperty(key = "faf.matchmaker.minority-bonus", value = "0")
    void testGameQualityWithoutMinorityBonusForEvenTeamsFarFromThePeak() {
        Search search = single(3000);
        Team team = team(search, search, search, search);

        assertEquals(1.0, matchmaker.assignGameQuality(new Match(team, team), 4, RATING_PEAK).quality());
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    @TestConfigProperty(key = "faf.matchmaker.minority-bonus", value = "0")
    void testGameQualityIsAtMostOneWithoutBonuses(@SkipInject long seed) {
        Random random = new Random(seed);
        for (int attempt = 0; attempt < 100; attempt++) {
            Team teamA = team(randomSearch(random, 4));
            Team teamB = team(randomSearch(random, 4));

            double quality = matchmaker.assignGameQuality(new Match(teamA, teamB), 4, RATING_PEAK).quality();

            assertThat(quality, lessThanOrEqualTo(1.0));
        }
    }

    private static Search randomSearch(Random random, int size) {
        return new Search(mock(Party.class), IntStream.range(0, size)
                                                      .mapToObj(_ -> rating(random.nextInt(-500, 3000),
                                                                            random.nextInt(0, 30)))
                                                      .toList(), 0);
    }

    @ParameterizedTest
    @ValueSource(doubles = {-500, 0, 1000, 1500, 2500})
    void testMaximumGameQualityForEvenTeams(@SkipInject double displayedRating) {
        Search search = single(displayedRating);
        Team team = team(search, search, search, search);

        double quality = matchmaker.assignGameQuality(new Match(team, team), 4, RATING_PEAK).quality();

        assertThat(quality, greaterThanOrEqualTo(1.0));
        assertThat(quality, lessThanOrEqualTo(1.0 + MINORITY_BONUS));
    }

    @Test
    void testLowGameQualityForHighRatingDisparity() {
        List<Search> s = singles(100, 100, 4000, 4000, 4000, 4000, 100, 100);
        Match match = new Match(team(s.get(0), s.get(1), s.get(2), s.get(3)), team(s.get(4), s.get(5), s.get(6),
                                                                                   s.get(7)));

        assertThat(matchmaker.assignGameQuality(match, 4, RATING_PEAK).quality(), lessThan(0.0));
    }

    @Test
    void testLowGameQualityForUnfairTeams() {
        List<Search> s = singles(100, 100, 100, 100, 4000, 4000, 4000, 4000);
        Match match = new Match(team(s.get(0), s.get(1), s.get(2), s.get(3)), team(s.get(4), s.get(5), s.get(6),
                                                                                   s.get(7)));

        assertThat(matchmaker.assignGameQuality(match, 4, RATING_PEAK).quality(), lessThan(0.0));
    }

    /// Three singles against a party of two and a single, with two newbies among the singles.
    private static Match threeVsThree(double highestRating, int failedMatchingAttempts) {
        Team teamA = team(
                new Search(mock(Party.class), List.of(rating(highestRating, EXPERIENCED)), failedMatchingAttempts),
                new Search(mock(Party.class), List.of(rating(1000, 3)), failedMatchingAttempts),
                new Search(mock(Party.class), List.of(rating(950, EXPERIENCED)), failedMatchingAttempts));
        Team teamB = team(new Search(mock(Party.class), List.of(rating(1020, EXPERIENCED), rating(980, EXPERIENCED)),
                                     failedMatchingAttempts),
                          new Search(mock(Party.class), List.of(rating(1010, 5)), failedMatchingAttempts));
        return new Match(teamA, teamB);
    }

    @Test
    void testGameQualityTimeBonus() {
        double before = matchmaker.assignGameQuality(threeVsThree(1050, 0), 3, RATING_PEAK).quality();
        double after = matchmaker.assignGameQuality(threeVsThree(1050, 1), 3, RATING_PEAK).quality();

        // players / team size * time bonus + newbies / team size * newbie time bonus
        assertThat(after, closeTo(before + 6.0 / 3 * TIME_BONUS + 2.0 / 3 * NEWBIE_TIME_BONUS,
                                  1e-9));
    }

    @Test
    void testGameQualityTimeBonusWithoutNewbieBonusForHighRatedPlayer() {
        double before = matchmaker.assignGameQuality(threeVsThree(1500, 0), 3, RATING_PEAK).quality();
        double after = matchmaker.assignGameQuality(threeVsThree(1500, 1), 3, RATING_PEAK).quality();

        assertThat(after, closeTo(before + 6.0 / 3 * TIME_BONUS, 1e-9));
    }

    @Test
    void testGameQualityMaxTimeBonus() {
        double before = matchmaker.assignGameQuality(threeVsThree(1050, 0), 3, RATING_PEAK).quality();
        double after = matchmaker.assignGameQuality(threeVsThree(1050, 30), 3, RATING_PEAK).quality();

        assertThat(after, closeTo(
                before + 6.0 / 3 * MAXIMUM_TIME_BONUS + 2.0 / 3 * MAXIMUM_NEWBIE_TIME_BONUS, 1e-9));
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    void testPickNeighboringSearches(@SkipInject long seed) {
        Random random = new Random(seed);
        for (int attempt = 0; attempt < 100; attempt++) {
            List<Search> searches = IntStream.range(0, random.nextInt(2, 20))
                                             .mapToObj(_ -> randomSearch(random, random.nextInt(1, 5)))
                                             .toList();
            int index = random.nextInt(searches.size());

            TeamMatchmaker.pickNeighboringSearches(searches, index, 4)
                          .ifPresent(participants -> {
                              assertEquals(8, participants.stream().mapToInt(Search::size).sum());
                              assertThat(participants.getFirst(), sameInstance(searches.get(index)));
                          });
        }
    }

    @Test
    void testPickNeighboringSearchesWithTooFewPlayers() {
        List<Search> searches = singles(1000, 1100, 1200);

        assertTrue(TeamMatchmaker.pickNeighboringSearches(searches, 1, 2).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 9, 15})
    void testPickNeighboringSearchesFromStart(@SkipInject int count) {
        List<Search> searches = IntStream.range(0, count).mapToObj(i -> single(1000 + i)).toList();

        List<Search> participants = TeamMatchmaker.pickNeighboringSearches(searches, 0, 4).orElseThrow();

        assertEquals(Set.copyOf(searches.subList(0, 8)), Set.copyOf(participants));
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 9, 15})
    void testPickNeighboringSearchesFromEnd(@SkipInject int count) {
        List<Search> searches = IntStream.range(0, count).mapToObj(i -> single(1000 + i)).toList();

        List<Search> participants = TeamMatchmaker.pickNeighboringSearches(searches, count - 1, 4).orElseThrow();

        assertEquals(Set.copyOf(searches.subList(count - 8, count)), Set.copyOf(participants));
    }

    @Test
    void testPickNoncollidingGamesWithoutGames() {
        assertThat(matchmaker.pickNoncollidingGames(List.of()), is(empty()));
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    void testPickNoncollidingGames(@SkipInject long seed) {
        Random random = new Random(seed);
        List<Search> pool = IntStream.range(0, 12).mapToObj(_ -> single(random.nextInt(0, 2000))).toList();
        List<TeamMatchmaker.GameCandidate> games = IntStream.range(0, random.nextInt(1, 10)).mapToObj(_ -> {
            List<Search> shuffled = new ArrayList<>(pool);
            Collections.shuffle(shuffled, random);
            Match match = new Match(new Team(shuffled.subList(0, 2)), new Team(shuffled.subList(2, 4)));
            return new TeamMatchmaker.GameCandidate(match, random.nextDouble(0, 1.5));
        }).toList();

        List<Match> matches = matchmaker.pickNoncollidingGames(games);

        Set<Search> used = new HashSet<>();
        for (Match match : matches) {
            match.searches().forEach(search -> assertTrue(used.add(search), "Search used by two games"));
        }
        TeamMatchmaker.GameCandidate best = games.stream()
                                                 .max(Comparator.comparingDouble(
                                                         TeamMatchmaker.GameCandidate::quality))
                                                 .orElseThrow();
        if (best.quality() >= MINIMUM_GAME_QUALITY) {
            assertThat(matches.getFirst(), sameInstance(best.match()));
        } else {
            assertThat(matches, is(empty()));
        }
    }
}
