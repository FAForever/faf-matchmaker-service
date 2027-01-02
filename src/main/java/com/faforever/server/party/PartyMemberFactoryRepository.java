package com.faforever.server.party;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.LeaderboardRatingEntity;
import com.faforever.server.domain._LeaderboardRatingEntity;
import com.faforever.server.party.dto.LeaderboardRating;
import com.faforever.server.party.dto.PlayerName;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface PartyMemberFactoryRepository {

    @Find(LeaderboardRatingEntity.class)
    @Select("leaderboardId")
    @Select("totalGames")
    @Select("mean")
    @Select("deviation")
    List<LeaderboardRating> loadPlayerRatings(@By(_LeaderboardRatingEntity.PLAYER_ID) int playerId);

    @Query("""
           select p.name, c.tag from PlayerEntity p
           left join ClanMembershipEntity m on m.playerId = p.id
           left join m.clan c
           where p.id = :playerId""")
    Optional<PlayerName> loadPlayerName(int playerId);
}
