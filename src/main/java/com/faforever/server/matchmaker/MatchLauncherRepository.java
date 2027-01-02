package com.faforever.server.matchmaker;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.MapPoolMapVersionEntity;
import com.faforever.server.domain.MapVersionEntity;
import com.faforever.server.domain.MatchmakerQueueGameEntity;
import com.faforever.server.domain.MatchmakerQueueMapPoolEntity;
import com.faforever.server.matchmaker.dto.MapPoolMap;
import com.faforever.server.matchmaker.dto.QueueMapPool;
import jakarta.data.Limit;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface MatchLauncherRepository {

    @Query("select p from MatchmakerQueueMapPoolEntity p where p.matchmakerQueueEntity.id = :queueId order by p.id")
    @Transactional(Transactional.TxType.MANDATORY)
    List<MatchmakerQueueMapPoolEntity> loadQueueMapPoolEntities(int queueId);

    @Query("""
           select m from MapPoolMapVersionEntity m left join fetch m.mapVersion
           where m.mapPoolId in :mapPoolIds
           order by m.id""")
    @Transactional(Transactional.TxType.MANDATORY)
    List<MapPoolMapVersionEntity> loadMapPoolMapEntities(Set<Integer> mapPoolIds);

    /// The queue's map pools, in the order the Python server tries them.
    default List<QueueMapPool> loadMapPools(int queueId) {
        List<MatchmakerQueueMapPoolEntity> queueMapPools = loadQueueMapPoolEntities(queueId);
        if (queueMapPools.isEmpty()) {
            return List.of();
        }

        Set<Integer> mapPoolIds = queueMapPools.stream()
                                               .map(MatchmakerQueueMapPoolEntity::getMapPoolId)
                                               .collect(Collectors.toSet());
        Map<Integer, List<MapPoolMap>> mapsByPool = new LinkedHashMap<>();
        for (MapPoolMapVersionEntity entity : loadMapPoolMapEntities(mapPoolIds)) {
            MapPoolMap map = toMapPoolMap(entity);
            if (map != null) {
                mapsByPool.computeIfAbsent(entity.getMapPoolId(), _ -> new ArrayList<>()).add(map);
            }
        }

        return queueMapPools.stream()
                            .map(queueMapPool -> new QueueMapPool(queueMapPool.getMapPoolId(),
                                                                  queueMapPool.getMinRating(),
                                                                  queueMapPool.getMaxRating(),
                                                                  mapsByPool.getOrDefault(queueMapPool.getMapPoolId(),
                                                                                          List.of())))
                            .toList();
    }

    /// @return the map, or null if it has neither a map version nor parameters to generate it from
    private static @Nullable MapPoolMap toMapPoolMap(MapPoolMapVersionEntity entity) {
        MapVersionEntity mapVersion = entity.getMapVersion();
        if (mapVersion != null) {
            return new MapPoolMap.Uploaded(entity.getId(), entity.getWeight(), mapVersion.getId(),
                                           mapVersion.getMapFolderName());
        }

        String mapParams = entity.getMapParams();
        return mapParams == null ? null : new MapPoolMap.Generated(entity.getId(), entity.getWeight(), mapParams);
    }

    /// The maps of the player's most recent games of the queue that started after `since`, most recent first. A
    /// game without a map version counts against the limit but isn't returned.
    @Query("""
           select g.mapId from GamePlayerStatsEntity p
           join GameStatsEntity g on g.id = p.gameId
           join MatchmakerQueueGameEntity q on q.id.gameStatsId = g.id
           where p.playerId = :playerId and q.id.matchmakerQueueId = :queueId and g.startTime >= :since
           order by g.startTime desc, g.id desc""")
    List<@Nullable Integer> loadPlayedMapVersionIds(int playerId, int queueId, Instant since, Limit limit);

    @Insert
    void insertMatchmakerQueueGame(MatchmakerQueueGameEntity matchmakerQueueGame);
}
