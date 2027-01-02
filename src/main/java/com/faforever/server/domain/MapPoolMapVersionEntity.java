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

/// A map of a map pool: either an uploaded map version or, without one, a map generated from [#getMapParams].
@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "map_pool_map_version")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class MapPoolMapVersionEntity extends ReadableEntity {

    @Column(name = "map_pool_id")
    private int mapPoolId;

    @ManyToOne
    @JoinColumn(name = "map_version_id")
    private @Nullable MapVersionEntity mapVersion;

    @Column(name = "weight")
    private int weight;

    /// JSON, for example `{"type": "neroxis", "version": "1.8.5", "spawns": 2, "size": 512}`
    @Column(name = "map_params")
    private @Nullable String mapParams;
}
