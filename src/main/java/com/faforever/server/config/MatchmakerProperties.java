package com.faforever.server.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.time.Duration;
import java.util.List;

/// Matchmaker settings. The defaults are the Python server's.
@ConfigMapping(prefix = "faf.matchmaker")
public interface MatchmakerProperties {

    /// Players with at most this many games count as newbies.
    @WithDefault("10")
    int newbieMinGames();

    /// The mean newbies are matched as when they have no games; it moves linearly to their real mean over their first
    /// [#newbieMinGames] games.
    @WithDefault("500")
    double newbieBaseMean();

    /// A game with a player rated at least this doesn't get the newbie time bonus.
    @WithDefault("1400")
    double highRatedPlayerMinRating();

    /// A search with a player rated at least this uses the top player search expansion.
    @WithDefault("2000")
    double topPlayerMinRating();

    /// Team games below this quality aren't made.
    @WithDefault("0.4")
    double minimumGameQuality();

    /// The difference in cumulative team rating that makes a team game unplayable on its own.
    @WithDefault("250")
    double maximumRatingImbalance();

    /// The spread of search ratings that makes a team game unplayable on its own.
    @WithDefault("250")
    double maximumRatingDeviation();

    /// Team game quality added per failed matching attempt, for a full team's worth of players.
    @WithDefault("0.01")
    double timeBonus();

    @WithDefault("0.2")
    double maximumTimeBonus();

    /// Team game quality added per failed matching attempt, for a full team's worth of newbies.
    @WithDefault("0.25")
    double newbieTimeBonus();

    @WithDefault("3.0")
    double maximumNewbieTimeBonus();

    /// The largest team game quality bonus for searches rated far from the queue's rating peak.
    @WithDefault("1")
    double minorityBonus();

    /// The distance from the rating peak at which a search gets the full minority bonus.
    @WithDefault("1250")
    double minorityBonusRatingRange();

    /// How much a 1v1 search's lowest accepted match quality drops per failed matching attempt.
    @WithDefault("0.05")
    double searchExpansionStep();

    /// How far a 1v1 search's lowest accepted match quality drops at most.
    @WithDefault("0.25")
    double searchExpansionMax();

    /// [#searchExpansionStep] for searches with a top player, who are few and would rarely match otherwise.
    @WithDefault("0.15")
    double topPlayerSearchExpansionStep();

    @WithDefault("0.3")
    double topPlayerSearchExpansionMax();

    /// [#searchExpansionStep] for searches with a newbie.
    @WithDefault("0.1")
    double newbieSearchExpansionStep();

    @WithDefault("0.6")
    double newbieSearchExpansionMax();

    /// How long to wait for the game service to answer a request to lock a player for a queue.
    @WithDefault("10s")
    Duration lockRequestTimeout();

    /// How often the locks of the searching players are renewed, well within `faf.matchmaker-lock-duration`, so a
    /// renewal the game service misses doesn't let a lock expire.
    @SuppressWarnings("unused")
    @WithDefault("20s")
    Duration lockRenewalInterval();

    /// How long a queue waits after finding matches before it tries again.
    @WithDefault("30s")
    Duration popInterval();

    /// The TrueSkill environment, the same as the rating service's.
    TrueSkill trueskill();

    /// Choosing the maps of matchmaker games.
    Maps maps();

    /// Launching matchmaker games through the game service.
    Launch launch();

    interface Maps {

        /// Which of a game's players' displayed ratings pick the map pool.
        @WithDefault("mean")
        MapPoolRating mapPoolRating();

        /// How many of each player's most recent games of the queue, within the last day, count as played maps. More
        /// of them avoid more maps, which works against the players' vetoes when the pool is small.
        @WithDefault("1")
        int antiRepetitionLimit();

        /// A played map's weight moves to unplayed maps weighted at least this share of it, trying each threshold in
        /// turn. Higher thresholds only move it to maps about as likely, lower ones allow more varied replacements.
        @WithDefault("0.75,0.5")
        List<Double> antiRepetitionWeightBaseThresholds();

        /// How much maps played several times, or by several players, are avoided: closer to 1 avoids them less,
        /// closer to 0 more.
        @WithDefault("0.8")
        double antiRepetitionRepeatCountsFactor();
    }

    enum MapPoolRating {
        MEAN,
        MIN,
        MAX
    }

    interface Launch {

        /// How long to wait for the game service to answer a launch request.
        @WithDefault("10s")
        Duration requestTimeout();

        /// How long to wait for the game service to report whether an accepted game launched. The game service
        /// times out the launch itself, so this only guards against a lost result.
        @WithDefault("5m")
        Duration resultTimeout();
    }

    interface TrueSkill {

        @WithDefault("1500")
        double initialMean();

        @WithDefault("500")
        double initialDeviation();

        @WithDefault("240")
        double beta();

        /// TrueSkill's tau.
        @WithDefault("10")
        double dynamicsFactor();

        @WithDefault("0.1")
        double drawProbability();
    }
}
