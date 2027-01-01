package com.faforever.server.matchmaker;

import com.faforever.server.domain.DataStores;
import com.faforever.server.matchmaker.dto.QueueInfo;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.transaction.Transactional;

import java.util.List;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface MatchmakerQueueRegistryRepository {

    @Query("""
           select new QueueInfo(
                      m.id,
                      m.technicalName,
                      m.teamSize,
                      new com.faforever.server.matchmaker.dto.FeaturedMod(m.featuredMod.id, m.featuredMod.technicalName),
                      new com.faforever.server.matchmaker.dto.Leaderboard(m.leaderboard.id, m.leaderboard.technicalName),
                      m.params
           ) from MatchmakerQueueEntity m where m.enabled
           """)
    List<QueueInfo> loadActiveQueues();


}
