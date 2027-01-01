package com.faforever.server.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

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

    /// The TrueSkill environment, the same as the rating service's.
    TrueSkill trueskill();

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
