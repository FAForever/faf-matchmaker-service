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
@Table(name = "leaderboard_rating_journal")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class LeaderboardRatingJournalEntity extends ReadableEntity {

    @Column(name = "leaderboard_id")
    private int leaderboardId;

    @Column(name = "rating_mean_before")
    private double beforeMean;

    @Column(name = "rating_deviation_before")
    private double beforeDeviation;
}
