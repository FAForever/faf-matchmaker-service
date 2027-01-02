package com.faforever.server.matchmaker;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.FeaturedModEntity;
import com.faforever.server.domain.LeaderboardEntity;
import com.faforever.server.domain.MatchmakerQueueEntity;
import com.faforever.server.domain._MatchmakerQueueEntity;
import com.faforever.server.matchmaker.dto.FeaturedMod;
import com.faforever.server.matchmaker.dto.Leaderboard;
import com.faforever.server.matchmaker.dto.QueueInfo;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Repository;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface MatchmakerQueueRegistryRepository {

    @Find
    @Transactional(Transactional.TxType.MANDATORY)
    List<MatchmakerQueueEntity> loadQueues(@By(_MatchmakerQueueEntity.ENABLED) boolean enabled);

    default List<QueueInfo> loadActiveQueues() {
        return loadQueues(true).stream().map(matchmakerQueueEntity -> {
            FeaturedModEntity featuredMod = matchmakerQueueEntity.getFeaturedMod();
            return new QueueInfo(matchmakerQueueEntity.getId(), matchmakerQueueEntity.getTechnicalName(),
                                 matchmakerQueueEntity.getTeamSize(),
                                 new FeaturedMod(featuredMod.getId(), featuredMod.getTechnicalName()),
                                 toLeaderboard(matchmakerQueueEntity.getLeaderboard(), new HashSet<>()),
                                 matchmakerQueueEntity.getParams());
        }).toList();

    }

    private static @Nullable Leaderboard toLeaderboard(@Nullable LeaderboardEntity leaderboardEntity,
                                                       Set<Integer> seenLeaderboardIds) {
        if (leaderboardEntity == null || !seenLeaderboardIds.add(leaderboardEntity.getId())) {
            return null;
        }

        return new Leaderboard(leaderboardEntity.getId(), leaderboardEntity.getTechnicalName(),
                               toLeaderboard(leaderboardEntity.getInitializerLeaderboard(), seenLeaderboardIds));
    }


}
