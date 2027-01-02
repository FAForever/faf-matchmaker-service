package com.faforever.server.party;

import com.faforever.server.party.dto.LeaderboardRating;
import com.faforever.server.party.dto.PlayerName;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

@QuarkusComponentTest({Party.class, Party.Player.class})
class PartyMemberFactoryTest {

    private static final int PLAYER_ID = 1;
    private static final LeaderboardRating RATING = new LeaderboardRating(2, 10, 1500, 100);

    @Inject
    PartyMemberFactory partyMemberFactory;

    @InjectMock
    PartyMemberFactoryRepository partyMemberFactoryRepository;

    @Test
    void testCreatedPlayerHasNameClanAndRatings() {
        when(partyMemberFactoryRepository.loadPlayerName(PLAYER_ID))
                .thenReturn(Optional.of(new PlayerName("alice", "CLAN")));
        when(partyMemberFactoryRepository.loadPlayerRatings(PLAYER_ID)).thenReturn(List.of(RATING));

        Party.Player player = partyMemberFactory.create(PLAYER_ID);

        assertEquals(PLAYER_ID, player.getId());
        assertEquals("alice", player.getName());
        assertEquals("CLAN", player.getClanTag());
        assertEquals(RATING, player.getRating(RATING.leaderboardId()));
    }

    @Test
    void testUnknownPlayerNamedByTheirId() {
        when(partyMemberFactoryRepository.loadPlayerName(PLAYER_ID)).thenReturn(Optional.empty());
        when(partyMemberFactoryRepository.loadPlayerRatings(PLAYER_ID)).thenReturn(List.of());

        Party.Player player = partyMemberFactory.create(PLAYER_ID);

        assertEquals("1", player.getName());
        assertNull(player.getClanTag());
    }
}
