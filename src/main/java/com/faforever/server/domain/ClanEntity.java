package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "clan")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class ClanEntity extends ReadableEntity {

    @Column(name = "tag")
    private String tag;
}
