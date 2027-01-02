package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/// Marks a game as one the matchmaker launched from a queue.
@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "matchmaker_queue_game")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class MatchmakerQueueGameEntity {

    @EmbeddedId
    private Id id;

    public MatchmakerQueueGameEntity(int matchmakerQueueId, int gameStatsId) {
        this.id = new Id(matchmakerQueueId, gameStatsId);
    }

    @PersistenceUnit(DataStores.FAF_LOBBY)
    @Embeddable
    public record Id(
            @Column(name = "matchmaker_queue_id")
            int matchmakerQueueId,
            @Column(name = "game_stats_id")
            int gameStatsId
    ) {}
}
