package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.domain.DataStores;
import io.quarkus.cache.CacheResult;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.transaction.Transactional;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface TeamMatchmakerRepository {

    @Query("""
           select coalesce(avg(rating), 1000) from (
               select e.beforeMean - 3 * e.beforeDeviation as rating from LeaderboardRatingJournalEntity e
               where e.leaderboardId = :leaderboardId
               order by e.id desc
               limit 1000
           )""")
    @CacheResult(cacheName = "rating-peak")
    Double loadRatingPeak(int leaderboardId);

}
