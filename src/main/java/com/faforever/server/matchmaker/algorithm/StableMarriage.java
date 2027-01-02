package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.matchmaker.dto.SearchRating;
import de.gesundkrank.jskills.GameInfo;
import de.gesundkrank.jskills.ITeam;
import de.gesundkrank.jskills.Player;
import de.gesundkrank.jskills.Rating;
import de.gesundkrank.jskills.trueskill.TwoTeamTrueSkillCalculator;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/// Pairs teams by TrueSkill match quality with the stable marriage algorithm, ported from the Python server's
/// `StableMarriage` and `_MatchingGraph`. The [StableMarriageMatchmaker] pairs single searches with it and the
/// [BucketTeamMatchmaker] the teams it forms.
///
/// Every team ranks the opponents it would accept by match quality, and the pairing leaves no two teams that would
/// both rather play each other than their assigned opponents. A team accepts an opponent when the quality reaches
/// both teams' [#matchThreshold], which drops the longer their searches wait.
@Slf4j
@ApplicationScoped
class StableMarriage {

    /// Below this many teams every pair's quality is computed; from it on only each team's rating neighbours'.
    private static final int FULL_GRAPH_MAX_TEAMS = 30;

    /// A deviation at or above this means the mean says little, so [#averageMean] counts the mean as 0.
    private static final double UNCERTAIN_DEVIATION = 250;

    // Holds no state between calls
    private static final TwoTeamTrueSkillCalculator CALCULATOR = new TwoTeamTrueSkillCalculator();

    private final MatchmakerProperties properties;
    private final GameInfo gameInfo;

    StableMarriage(MatchmakerProperties properties) {
        this.properties = properties;
        MatchmakerProperties.TrueSkill trueSkill = properties.trueskill();
        this.gameInfo = new GameInfo(trueSkill.initialMean(), trueSkill.initialDeviation(), trueSkill.beta(),
                                     trueSkill.dynamicsFactor(), trueSkill.drawProbability());
    }

    /// An opponent a team would accept and the match quality against it.
    record Edge(
            Team opponent,
            double quality
    ) {}

    /// @param matches   the pairs, in the order their first team was given
    /// @param unmatched the teams without an opponent, in the order they were given
    record Result(
            List<Match> matches,
            List<Team> unmatched
    ) {}

    Result match(List<Team> teams) {
        LOG.debug("Matching {} teams with stable marriage", teams.size());
        Map<Team, List<Edge>> graph = teams.size() < FULL_GRAPH_MAX_TEAMS ? buildFullGraph(teams) :
                                      buildFastGraph(teams);
        removeIsolated(graph);
        Map<Team, Team> opponents = stableMarriage(graph);

        List<Match> matches = new ArrayList<>();
        Set<Team> matched = new HashSet<>();
        for (Team team : teams) {
            Team opponent = opponents.get(team);
            if (opponent != null && matched.add(team)) {
                matched.add(opponent);
                matches.add(new Match(team, opponent));
            }
        }
        List<Team> unmatched = teams.stream().filter(team -> !matched.contains(team)).toList();
        return new Result(matches, unmatched);
    }

    /// The TrueSkill match quality of `team` playing against `other`, with the newbies' adjusted ratings.
    double quality(Team team, Team other) {
        return CALCULATOR.calculateMatchQuality(gameInfo, List.of(trueSkillTeam(team), trueSkillTeam(other)));
    }

    private ITeam trueSkillTeam(Team team) {
        de.gesundkrank.jskills.Team trueSkillTeam = new de.gesundkrank.jskills.Team();
        List<Rating> ratings = adjustedRatings(team);
        for (int i = 0; i < ratings.size(); i++) {
            trueSkillTeam.addPlayer(new Player<>(i), ratings.get(i));
        }
        return trueSkillTeam;
    }

    /// The ratings the team is matched with: a newbie's mean is interpolated between the newbie base mean and their
    /// real mean by their game count, so new players start against weaker opponents.
    List<Rating> adjustedRatings(Team team) {
        return team.searches().stream().flatMap(search -> search.playerRatings().values().stream()).map(rating -> {
            if (!isNewbie(rating)) {
                return new Rating(rating.mean(), rating.deviation());
            }
            int newbieMinGames = properties.newbieMinGames();
            int games = rating.totalGames();
            double adjustedMean = ((newbieMinGames - games) * properties.newbieBaseMean() + games * rating.mean())
                                  / newbieMinGames;
            return new Rating(adjustedMean, rating.deviation());
        }).toList();
    }

    private boolean isNewbie(SearchRating rating) {
        return rating.totalGames() <= properties.newbieMinGames();
    }

    /// The lowest match quality the team accepts: that of its least demanding search.
    double matchThreshold(Team team) {
        return team.searches().stream().mapToDouble(this::matchThreshold).min().orElseThrow();
    }

    /// 80% of the quality of a game against a copy of the search, lowered by its search expansion.
    private double matchThreshold(Search search) {
        Team alone = new Team(List.of(search));
        return Math.max(0.8 * quality(alone, alone) - searchExpansion(search), 0);
    }

    private double searchExpansion(Search search) {
        int attempts = search.failedMatchingAttempts();
        boolean hasTopPlayer = search.playerRatings()
                                     .values()
                                     .stream()
                                     .anyMatch(rating -> rating.displayedRating() >= properties.topPlayerMinRating());
        if (hasTopPlayer) {
            return Math.min(attempts * properties.topPlayerSearchExpansionStep(),
                            properties.topPlayerSearchExpansionMax());
        }
        if (search.playerRatings().values().stream().anyMatch(this::isNewbie)) {
            return Math.min(attempts * properties.newbieSearchExpansionStep(), properties.newbieSearchExpansionMax());
        }
        return Math.min(attempts * properties.searchExpansionStep(), properties.searchExpansionMax());
    }

    /// The average of the adjusted means, counting uncertain ones as 0.
    double averageMean(Team team) {
        return adjustedRatings(team).stream()
                                    .mapToDouble(rating -> rating.getStandardDeviation() < UNCERTAIN_DEVIATION ?
                                                           rating.getMean() :
                                                           0)
                                    .average()
                                    .orElseThrow();
    }

    /// The graph of acceptable pairings over every pair of teams. Each team's edges are sorted by ascending quality, so
    /// the preferred opponent is last.
    Map<Team, List<Edge>> buildFullGraph(List<Team> teams) {
        Map<Team, List<Edge>> graph = emptyGraph(teams);
        Map<Team, Double> thresholds = thresholds(teams);
        for (int i = 0; i < teams.size(); i++) {
            for (int j = i + 1; j < teams.size(); j++) {
                addEdgeIfPossible(graph, thresholds, teams.get(i), teams.get(j));
            }
        }
        sortEdges(graph);
        return graph;
    }

    /// Approximately the graph of [#buildFullGraph], but only with pairs among a few rating neighbours.
    Map<Team, List<Edge>> buildFastGraph(List<Team> teams) {
        Map<Team, List<Edge>> graph = emptyGraph(teams);
        Map<Team, Double> thresholds = thresholds(teams);
        List<Team> sorted = teams.stream().sorted(Comparator.comparingDouble(this::averageMean)).toList();
        int neighboursToCheck = floorLog2(Math.max(16, sorted.size())) / 2;
        for (int i = 0; i < sorted.size(); i++) {
            for (int j = i + 1; j < Math.min(sorted.size(), i + 1 + neighboursToCheck); j++) {
                addEdgeIfPossible(graph, thresholds, sorted.get(i), sorted.get(j));
            }
        }
        sortEdges(graph);
        return graph;
    }

    /// Insertion ordered: [#stableMarriage] lets the teams propose in this order, which decides who gets matched, as
    /// the Python server's dicts do.
    private static Map<Team, List<Edge>> emptyGraph(List<Team> teams) {
        Map<Team, List<Edge>> graph = LinkedHashMap.newLinkedHashMap(teams.size());
        teams.forEach(team -> graph.put(team, new ArrayList<>()));
        return graph;
    }

    private Map<Team, Double> thresholds(List<Team> teams) {
        Map<Team, Double> thresholds = HashMap.newHashMap(teams.size());
        teams.forEach(team -> thresholds.put(team, matchThreshold(team)));
        return thresholds;
    }

    private void addEdgeIfPossible(Map<Team, List<Edge>> graph, Map<Team, Double> thresholds, Team team,
                                   Team other) {
        double quality = quality(team, other);
        double teamThreshold = Objects.requireNonNull(thresholds.get(team));
        double otherThreshold = Objects.requireNonNull(thresholds.get(other));
        // Quality is symmetric, so one edge in each direction
        if (quality >= teamThreshold && quality >= otherThreshold) {
            LOG.debug("Quality between {} and {}: {} thresholds: [{}, {}]. Will be considered during stable marriage.",
                      team.searches(), other.searches(), quality, teamThreshold, otherThreshold);
            Objects.requireNonNull(graph.get(team)).add(new Edge(other, quality));
            Objects.requireNonNull(graph.get(other)).add(new Edge(team, quality));
        } else {
            LOG.debug("Quality between {} and {}: {} thresholds: [{}, {}]. Will be discarded for stable marriage.",
                      team.searches(), other.searches(), quality, teamThreshold, otherThreshold);
        }
    }

    private static void sortEdges(Map<Team, List<Edge>> graph) {
        graph.values().forEach(edges -> edges.sort(Comparator.comparingDouble(Edge::quality)));
    }

    /// Removes the teams without any acceptable opponent. Assumes every edge has its reverse edge.
    static void removeIsolated(Map<Team, List<Edge>> graph) {
        graph.values().removeIf(List::isEmpty);
    }

    /// Runs rounds of proposals, in the iteration order of `graph`, until the matching is maximal and stable.
    /// Consumes the edges of `graph`.
    ///
    /// @return every matched team's opponent, in both directions
    Map<Team, Team> stableMarriage(Map<Team, List<Edge>> graph) {
        Map<Team, Team> opponents = new HashMap<>();
        int maxDegree = graph.values().stream().mapToInt(List::size).max().orElse(0);
        for (int round = 0; round < maxDegree; round++) {
            LOG.debug("Round {} of stable marriage, currently {} matches", round, opponents.size() / 2);
            if (opponents.size() == graph.size()) {
                break;
            }

            for (Map.Entry<Team, List<Edge>> entry : graph.entrySet()) {
                Team team = entry.getKey();
                List<Edge> edges = entry.getValue();
                if (opponents.containsKey(team) || edges.isEmpty()) {
                    continue;
                }
                Edge preferred = edges.removeLast();
                propose(opponents, team, preferred.opponent(), preferred.quality());
            }
        }
        return opponents;
    }

    /// The preferred opponent accepts if it is unmatched or the proposal beats its current match, which it then
    /// leaves.
    private void propose(Map<Team, Team> opponents, Team team, Team preferred, double quality) {
        Team currentOpponent = opponents.get(preferred);
        if (currentOpponent == null) {
            opponents.put(team, preferred);
            opponents.put(preferred, team);
            return;
        }

        if (quality > quality(preferred, currentOpponent)) {
            LOG.debug("Unmatching {} and {}", preferred.searches(), currentOpponent.searches());
            opponents.remove(currentOpponent);
            opponents.put(team, preferred);
            opponents.put(preferred, team);
        }
    }

    private static int floorLog2(int value) {
        return Integer.SIZE - 1 - Integer.numberOfLeadingZeros(value);
    }
}
