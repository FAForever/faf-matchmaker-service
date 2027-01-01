package com.faforever.server.party;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.LeaderboardEntity;
import com.faforever.server.domain._LeaderboardEntity;
import com.faforever.server.party.dto.Leaderboard;
import io.quarkus.cache.CacheResult;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface PartyMemberRegistryRepository {

    @Find(LeaderboardEntity.class)
    @Select("id")
    @Select("technicalName")
    @CacheResult(cacheName = "leaderboard-by-technical-name")
    @Nullable
    Leaderboard loadLeaderboard(@By(_LeaderboardEntity.TECHNICAL_NAME) String technicalName);

    @Query("select case when count(ff) > 0 then true else false end from FriendOrFoeEntity ff where ff.id.playerId = :playerId and ff.id.subjectId = :subjectId and ff.status = com.faforever.server.domain.FriendOrFoeEntity.Status.FOE")
    boolean isPlayerFoe(int playerId, int subjectId);
}
