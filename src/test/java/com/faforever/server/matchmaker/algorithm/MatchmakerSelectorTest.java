package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.matchmaker.dto.FeaturedMod;
import com.faforever.server.matchmaker.dto.Leaderboard;
import com.faforever.server.matchmaker.dto.QueueInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.sameInstance;
import static org.mockito.Mockito.mock;

class MatchmakerSelectorTest {

    private TeamMatchmaker teamMatchmaker;
    private StableMarriageMatchmaker stableMarriageMatchmaker;
    private MatchmakerSelector matchmakerSelector;

    @BeforeEach
    void setUp() {
        teamMatchmaker = mock(TeamMatchmaker.class);
        stableMarriageMatchmaker = mock(StableMarriageMatchmaker.class);
        matchmakerSelector = new MatchmakerSelector(teamMatchmaker, stableMarriageMatchmaker);
    }

    private static QueueInfo queueInfo(int teamSize) {
        return new QueueInfo(1, "queue", teamSize, new FeaturedMod(1, "faf"), new Leaderboard(1, "ladder", null), null);
    }

    @Test
    void testSelectsStableMarriageFor1v1() {
        assertThat(matchmakerSelector.select(queueInfo(1)), sameInstance(stableMarriageMatchmaker));
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4})
    void testSelectsTeamMatchmakerForTeamQueues(int teamSize) {
        assertThat(matchmakerSelector.select(queueInfo(teamSize)), sameInstance(teamMatchmaker));
    }
}
