package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "matchmaker_queue_map_pool")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class MatchmakerQueueMapPoolEntity extends ReadableEntity {

    @ManyToOne
    @JoinColumn(name = "matchmaker_queue_id")
    private MatchmakerQueueEntity matchmakerQueueEntity;

    @Column(name = "map_pool_id")
    private int mapPoolId;

    @Column(name = "min_rating")
    private @Nullable Integer minRating;

    @Column(name = "max_rating")
    private @Nullable Integer maxRating;

    @Column(name = "veto_tokens_per_player")
    private int vetoTokensPerPlayer;

    @Column(name = "max_tokens_per_map")
    private int maxTokensPerMap;

    @Column(name = "minimum_maps_after_veto")
    private double enabled;


}
