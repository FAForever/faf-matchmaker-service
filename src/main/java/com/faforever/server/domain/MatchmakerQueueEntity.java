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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "matchmaker_queue")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class MatchmakerQueueEntity extends AbstractEntity {

    @Column(name = "technical_name")
    private String technicalName;

    @ManyToOne
    @JoinColumn(name = "featured_mod_id")
    private FeaturedModEntity featuredMod;

    @ManyToOne
    @JoinColumn(name = "leaderboard_id")
    private LeaderboardEntity leaderboard;

    @Column(name = "params")
    @JdbcTypeCode(SqlTypes.JSON)
    private String params;

    @Column(name = "team_size")
    private int teamSize;

    @Column(name = "enabled")
    private boolean enabled;


}
