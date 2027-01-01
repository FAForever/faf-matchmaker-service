package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.party.Party;
import com.faforever.server.party.dto.LeaderboardRating;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

/// Ported from the matchmaker cases of the Python server's `test_matchmaker_algorithm_stable_marriage.py`;
/// [StableMarriageTest] has the graph and pairing cases.
@QuarkusComponentTest(StableMarriage.class)
class StableMarriageMatchmakerTest {

    // The MatchmakerProperties defaults
    private static final int NEWBIE_MIN_GAMES = 10;
    private static final int RATING_PEAK = 1000;

    @Inject
    StableMarriageMatchmaker matchmaker;

    private static Search search(double mean, double deviation, int games, int failedMatchingAttempts) {
        return new Search(mock(Party.class), List.of(new LeaderboardRating(1, games, mean, deviation)),
                          failedMatchingAttempts);
    }

    private static Search search(double mean, double deviation, int games) {
        return search(mean, deviation, games, 0);
    }

    private static Set<Set<Search>> matchSets(MatchmakerResult result) {
        Set<Set<Search>> matchSets = new HashSet<>();
        result.matches().forEach(match -> matchSets.add(Set.copyOf(match.searches().toList())));
        return matchSets;
    }

    @Test
    void testNewbiesWithBigRatingDifferenceAreMatchedAfterFailedMatching() {
        // The lower end of the ratings people typically have after the newbie games
        assertNewbiesMatchOnlyAfterFailedAttempts(100);
    }

    @Test
    void testNewbiesWithBigRatingDifferenceAreMatchedAfterFailedMatching2() {
        // The upper end of the ratings people typically have after the newbie games
        assertNewbiesMatchOnlyAfterFailedAttempts(1300);
    }

    private void assertNewbiesMatchOnlyAfterFailedAttempts(double secondMean) {
        MatchmakerResult before = matchmaker.find(
                List.of(search(1500, 500, 0), search(secondMean, 160, NEWBIE_MIN_GAMES)), 1, RATING_PEAK);

        assertThat(before.matches(), is(empty()));
        assertEquals(2, before.unmatched().size());

        MatchmakerResult after = matchmaker.find(
                List.of(search(1500, 500, 0, 6), search(secondMean, 160, NEWBIE_MIN_GAMES, 6)), 1,
                RATING_PEAK);

        assertEquals(1, after.matches().size());
        assertThat(after.unmatched(), is(empty()));
    }

    @Test
    void testStableMarriageDoesNotMatchNewAndOldPlayersWithBigRatingDifference() {
        Search newPlayer = search(1500, 500, 0, 100);
        Search oldPlayer = search(1000, 75, 100, 100);

        MatchmakerResult result = matchmaker.find(List.of(newPlayer, oldPlayer), 1, RATING_PEAK);

        assertThat(result.matches(), is(empty()));
        assertEquals(2, result.unmatched().size());
    }

    @Test
    void testNewbiesAreMatchedWithNewbies() {
        Search newbie1 = search(0, 500, 9, 6);
        Search newbie2 = search(750, 500, 9, 6);
        Search pro = search(1500, 70, 100, 6);

        MatchmakerResult result = matchmaker.find(List.of(newbie1, pro, newbie2), 1, RATING_PEAK);

        assertThat(matchSets(result), hasItem(Set.of(newbie1, newbie2)));
        assertEquals(List.of(pro), result.unmatched());
    }

    @Test
    void testMatchmaker() {
        Search newbieThatMatches1 = search(1450, 500, 1);
        Search newbieThatMatches2 = search(1550, 500, 1);
        Search newbieAlone = search(200, 400, 9);
        Search proThatMatches1 = search(1800, 60, 101, 1);
        Search proThatMatches2 = search(1750, 50, 100, 1);
        Search proAlone = search(1550, 70, 100, 1);
        Search topPlayer = search(2100, 50, 200, 1);

        MatchmakerResult result = matchmaker.find(
                List.of(newbieThatMatches1, newbieThatMatches2, newbieAlone, proThatMatches1, proThatMatches2,
                        proAlone, topPlayer), 1, RATING_PEAK);

        assertThat(matchSets(result), containsInAnyOrder(Set.of(newbieThatMatches1, newbieThatMatches2),
                                                         Set.of(proThatMatches1, proThatMatches2)));
        assertThat(result.unmatched(), containsInAnyOrder(newbieAlone, proAlone, topPlayer));
    }

    @Test
    void testMatchmakerWithManySearchesUsesEveryMatchOnce() {
        List<Search> searches = IntStream.range(0, 40).mapToObj(_ -> search(1500, 500, 1)).toList();

        MatchmakerResult result = matchmaker.find(searches, 1, RATING_PEAK);

        assertThat(result.matches(), not(empty()));
        List<Search> seen = new ArrayList<>(result.unmatched());
        result.matches().forEach(match -> seen.addAll(match.searches().toList()));
        assertEquals(searches.size(), seen.size());
        assertEquals(Set.copyOf(searches), Set.copyOf(seen));
    }
}
