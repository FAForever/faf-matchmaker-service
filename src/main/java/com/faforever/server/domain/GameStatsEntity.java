package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.time.Instant;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "game_stats")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class GameStatsEntity extends ReadableEntity {

    @Column(name = "startTime")
    private Instant startTime;

    /// The map version id
    @Column(name = "mapId")
    private @Nullable Integer mapId;
}
