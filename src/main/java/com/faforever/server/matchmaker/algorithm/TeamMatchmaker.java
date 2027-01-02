package com.faforever.server.matchmaker.algorithm;

import com.faforever.server.config.MatchmakerProperties;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/// Matchmaker for teams of varied size, ported from the Python server's `TeamMatchMaker`.
///
/// 1. Sort all searches by average rating.
/// 2. For every search, take it and its neighbours, alternating between lower and higher rated ones, until there are
///    enough players for a full game. A neighbour that would overfill the game is skipped.
/// 3. Split those searches into two teams: if one search already fills a team, or fills it but for one player, the
///    split is direct; otherwise the Karmarkar-Karp heuristic balances the cumulative ratings.
/// 4. Rate every such game by its fairness, its rating spread and the time its searches have waited.
/// 5. Drop the games below the minimum quality, then greedily take the best games whose searches don't overlap.
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
class TeamMatchmaker implements Matchmaker {

    /// Added per player to each search's rating during Karmarkar-Karp. It makes every value positive, which the
    /// heuristic needs, and pushes it strongly towards giving both teams the same number of players.
    private static final double KARMARKAR_KARP_PLAYER_OFFSET = 5000;

    private final TeamMatchmakerRepository teamMatchmakerRepository;

    private final MatchmakerProperties properties;

    /// A possible game and its quality, which is this matchmaker's own measure and not the TrueSkill quality.
    record GameCandidate(
            Match match,
            double quality
    ) {}

    @Override
    public MatchmakerResult find(Collection<Search> searches, int teamSize, int leaderboardId) {
        if (searches.isEmpty()) {
            return new MatchmakerResult(List.of(), List.of());
        }

        double ratingPeak = teamMatchmakerRepository.loadRatingPeak(leaderboardId);

        List<Search> searchesSorted = searches.stream()
                                              .sorted(Comparator.comparingDouble(Search::averageDisplayedRating))
                                              .toList();
        LOG.debug("Starting team matchmaking for searches {}", searchesSorted);

        List<GameCandidate> possibleGames = new ArrayList<>();
        for (int index = 0; index < searchesSorted.size(); index++) {
            LOG.debug("Building game for {}", searchesSorted.get(index));
            pickNeighboringSearches(searchesSorted, index, teamSize)
                    .flatMap(participants -> makeTeams(participants, teamSize))
                    .map(match -> assignGameQuality(match, teamSize, ratingPeak))
                    .ifPresent(possibleGames::add);
        }

        if (LOG.isDebugEnabled()) {
            LOG.debug("Found {} possible games", possibleGames.size());
            possibleGames.forEach(game -> {
                Match match = game.match();
                LOG.debug("{} vs {} rating disparity: {} quality: {}", match.teamA().searches(),
                          match.teamB().searches(),
                          match.teamA().cumulativeRating() - match.teamB().cumulativeRating(), game.quality());
            });
        }

        List<Match> matches = pickNoncollidingGames(possibleGames);
        Set<Search> matchedSearches = new HashSet<>();
        matches.forEach(match -> match.searches().forEach(matchedSearches::add));
        List<Search> unmatched = searchesSorted.stream().filter(search -> !matchedSearches.contains(search)).toList();
        return new MatchmakerResult(matches, unmatched);
    }

    /// Picks the search at `index` and then its neighbours in `searches`, alternating between the lower and the
    /// higher side, until there are exactly enough players for a full game.
    ///
    /// @return empty if the searches can't fill a game
    static Optional<List<Search>> pickNeighboringSearches(List<Search> searches, int index, int teamSize) {
        int playersNeeded = teamSize * 2;
        int lowerIndex = index - 1;
        int higherIndex = index + 1;
        boolean pickLower = true;

        Search candidate = searches.get(index);
        List<Search> participants = new ArrayList<>(List.of(candidate));
        int numberOfPlayers = candidate.size();

        // Once one side runs out every other pick comes up empty; two empty picks in a row mean both sides have.
        boolean previousPickEmpty = false;
        while (numberOfPlayers < playersNeeded) {
            Search next;
            if (pickLower) {
                next = lowerIndex >= 0 ? searches.get(lowerIndex--) : null;
            } else {
                next = higherIndex < searches.size() ? searches.get(higherIndex++) : null;
            }
            pickLower = !pickLower;

            if (next == null) {
                if (previousPickEmpty) {
                    LOG.debug("Couldn't pick enough players for a full game");
                    return Optional.empty();
                }
                previousPickEmpty = true;
                continue;
            }
            previousPickEmpty = false;

            if (numberOfPlayers + next.size() <= playersNeeded) {
                participants.add(next);
                numberOfPlayers += next.size();
            }
        }
        return Optional.of(participants);
    }

    /// Splits the searches into two teams of `teamSize` players with cumulative ratings as close as possible.
    ///
    /// @return empty if the party sizes can't be split into two full teams, for example (3, 3, 2) for 4v4
    Optional<Match> makeTeams(List<Search> participants, int teamSize) {
        if (participants.size() < 2) {
            return Optional.empty();
        }

        double averageRating = averageRating(participants);
        Map<Integer, List<Search>> searchesBySize = new LinkedHashMap<>();
        participants.forEach(
                search -> searchesBySize.computeIfAbsent(search.size(), _ -> new ArrayList<>()).add(search));

        List<Search> fullSearches = searchesBySize.getOrDefault(teamSize, List.of());
        List<Search> almostFullSearches = searchesBySize.getOrDefault(teamSize - 1, List.of());

        List<Search> teamA;
        List<Search> remaining = participants;
        if (!fullSearches.isEmpty()) {
            teamA = List.of(fullSearches.getLast());
        } else if (!almostFullSearches.isEmpty()) {
            // Removed so that for 2v2 the search can't be its own filler
            Search search = almostFullSearches.removeLast();
            Optional<Search> filler = findMostBalancedFiller(averageRating, search,
                                                             searchesBySize.getOrDefault(1, List.of()));
            if (filler.isEmpty()) {
                return Optional.empty();
            }
            teamA = List.of(search, filler.get());
        } else {
            KarmarkarKarpPartition partition = runKarmarkarKarp(participants);
            teamA = partition.teamA();
            remaining = partition.teamB();
        }

        List<Search> finalTeamA = teamA;
        List<Search> teamB = remaining.stream().filter(search -> !finalTeamA.contains(search)).toList();

        int teamASize = teamA.stream().mapToInt(Search::size).sum();
        int teamBSize = teamB.stream().mapToInt(Search::size).sum();
        if (teamASize != teamSize || teamBSize != teamSize) {
            LOG.debug("Failed to split {} into even teams", participants);
            return Optional.empty();
        }

        Match match = new Match(new Team(teamA), new Team(teamB));
        LOG.debug("Made teams with target cumulative rating {} and average rating {}: {} ({}) vs {} ({})",
                  participants.stream().mapToDouble(Search::cumulativeDisplayedRating).sum() / 2, averageRating, teamA,
                  match.teamA().cumulativeRating(), teamB, match.teamB().cumulativeRating());
        return Optional.of(match);
    }

    /// Picks the single player that brings the team with `search` closest to the average rating. The highest or
    /// lowest rated player could overshoot it.
    private static Optional<Search> findMostBalancedFiller(double averageRating, Search search,
                                                           List<Search> singlePlayerSearches) {
        Optional<Search> filler = singlePlayerSearches.stream()
                                                      .min(Comparator.comparingDouble(
                                                              single -> Math.abs(averageRating - averageRating(
                                                                      List.of(search, single)))));
        if (filler.isEmpty()) {
            LOG.debug("No single player search to complete a team with {}", search);
        }
        return filler;
    }

    private record KarmarkarKarpPartition(
            List<Search> teamA,
            List<Search> teamB
    ) {}

    private sealed interface Container {
        double rating();
    }

    private record Leaf(
            double rating,
            Search search
    ) implements Container {}

    /// The difference of two containers, which therefore go in different teams: `larger` in the team this node is
    /// in, `smaller` in the other one.
    private record Difference(
            double rating,
            Container larger,
            Container smaller
    ) implements Container {}

    /// Partitions the searches with the largest differencing method
    /// ([...](https://en.wikipedia.org/wiki/Largest_differencing_method)). Needs at least two searches.
    private static KarmarkarKarpPartition runKarmarkarKarp(List<Search> searches) {
        LOG.debug("Running Karmarkar-Karp to partition the teams");

        // Kept sorted by ascending rating; equal ratings keep their insertion order, so the newest is taken first.
        List<Container> containers = new ArrayList<>(searches.stream()
                                                             .<Container>map(search -> new Leaf(
                                                                     KARMARKAR_KARP_PLAYER_OFFSET * search.size()
                                                                     + search.cumulativeDisplayedRating(), search))
                                                             .sorted(Comparator.comparingDouble(Container::rating))
                                                             .toList());

        Container larger = containers.removeLast();
        Container smaller = containers.removeLast();
        while (true) {
            insertSorted(containers, new Difference(larger.rating() - smaller.rating(), larger, smaller));
            larger = containers.removeLast();
            if (containers.isEmpty()) {
                break;
            }
            smaller = containers.removeLast();
        }
        LOG.debug("Rating disparity: {}", larger.rating());

        Difference root = (Difference) larger;
        List<Search> teamA = new ArrayList<>();
        List<Search> teamB = new ArrayList<>();
        Deque<Container> containersA = new ArrayDeque<>(List.of(root.larger()));
        Deque<Container> containersB = new ArrayDeque<>(List.of(root.smaller()));
        while (!containersA.isEmpty() || !containersB.isEmpty()) {
            if (!containersA.isEmpty()) {
                switch (containersA.pop()) {
                    case Difference(_, Container first, Container second) -> {
                        containersA.push(first);
                        containersB.push(second);
                    }
                    case Leaf(_, Search search) -> teamA.add(search);
                }
            }
            if (!containersB.isEmpty()) {
                switch (containersB.pop()) {
                    case Difference(_, Container first, Container second) -> {
                        containersB.push(first);
                        containersA.push(second);
                    }
                    case Leaf(_, Search search) -> teamB.add(search);
                }
            }
        }
        return new KarmarkarKarpPartition(teamA, teamB);
    }

    private static void insertSorted(List<Container> containers, Container container) {
        int index = Collections.binarySearch(containers, container, Comparator.comparingDouble(Container::rating));
        if (index < 0) {
            index = -index - 1;
        } else {
            // Insert after every container of equal rating
            while (index < containers.size() && containers.get(index).rating() == container.rating()) {
                index++;
            }
        }
        containers.add(index, container);
    }

    GameCandidate assignGameQuality(Match match, int teamSize, double ratingPeak) {
        double newbieBonus = 0;
        double timeBonus = 0;
        double minorityBonus = 0;
        List<Double> ratings = new ArrayList<>();
        for (Search search : match.searches().toList()) {
            ratings.add(search.averageDisplayedRating());
            // The time bonus of a game doesn't depend on the team size or on whether its players are premade.
            double normalizedSize = (double) search.size() / teamSize;
            double searchTimeBonus = search.failedMatchingAttempts() * properties.timeBonus() * normalizedSize;
            timeBonus += Math.min(searchTimeBonus, properties.maximumTimeBonus() * normalizedSize);

            long newbies = search.playerRatings()
                                 .values()
                                 .stream()
                                 .filter(rating -> rating.totalGames() <= properties.newbieMinGames())
                                 .count();
            double searchNewbieBonus = search.failedMatchingAttempts() * properties.newbieTimeBonus() * newbies
                                       / teamSize;
            newbieBonus += Math.min(searchNewbieBonus, properties.maximumNewbieTimeBonus() * newbies / teamSize);

            minorityBonus += Math.pow(
                    (search.averageDisplayedRating() - ratingPeak) / properties.minorityBonusRatingRange(), 4)
                             * normalizedSize * properties.minorityBonus();
        }
        minorityBonus = Math.min(minorityBonus, properties.minorityBonus());

        double ratingDisparity = Math.abs(match.teamA().cumulativeRating() - match.teamB().cumulativeRating());
        double unfairness = ratingDisparity / properties.maximumRatingImbalance();
        double deviation = populationStandardDeviation(ratings);
        double ratingVariety = deviation / properties.maximumRatingDeviation();

        // A cone in the unfairness/rating variety plane that the time bonuses slowly raise
        double quality = 1 - Math.sqrt(unfairness * unfairness + ratingVariety * ratingVariety) + timeBonus
                         + minorityBonus;
        boolean hasHighRatedPlayer = Math.max(maxRating(match.teamA()), maxRating(match.teamB()))
                                     >= properties.highRatedPlayerMinRating();
        if (!hasHighRatedPlayer) {
            quality += newbieBonus;
        }
        LOG.debug("Bonuses: {} rating disparity: {} -> unfairness: {} deviation: {} -> variety: {} -> quality: {}",
                  newbieBonus + timeBonus + minorityBonus, ratingDisparity, unfairness, deviation, ratingVariety,
                  quality);
        return new GameCandidate(match, quality);
    }

    /// Greedily picks the games with disjoint searches, best quality first. This can miss better combinations, but
    /// testing on the Python server showed no benefit from a more thorough algorithm over many matchmaker runs.
    List<Match> pickNoncollidingGames(List<GameCandidate> games) {
        List<GameCandidate> goodGames = new ArrayList<>(
                games.stream().filter(game -> game.quality() >= properties.minimumGameQuality()).toList());
        LOG.debug("{} games left after removing games with quality below {}", goodGames.size(),
                  properties.minimumGameQuality());
        // Stable ascending sort, taken in reverse: of equal games the last one built wins, as in the Python server.
        goodGames.sort(Comparator.comparingDouble(GameCandidate::quality));

        List<Match> matches = new ArrayList<>();
        Set<Search> usedSearches = new HashSet<>();
        for (GameCandidate game : goodGames.reversed()) {
            List<Search> searches = game.match().searches().toList();
            if (searches.stream().noneMatch(usedSearches::contains)) {
                matches.add(game.match());
                usedSearches.addAll(searches);
            }
        }

        if (LOG.isDebugEnabled()) {
            matches.forEach(match -> LOG.debug("Chose game {} vs {}", match.teamA().searches(),
                                               match.teamB().searches()));
        }
        return matches;
    }

    private static double averageRating(List<Search> searches) {
        return searches.stream().mapToDouble(Search::cumulativeDisplayedRating).sum()
               / searches.stream().mapToInt(Search::size).sum();
    }

    private static double maxRating(Team team) {
        return team.displayedRatings().max().orElseThrow();
    }

    private static double populationStandardDeviation(List<Double> values) {
        double mean = values.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
        double variance = values.stream().mapToDouble(value -> (value - mean) * (value - mean)).sum() / values.size();
        return Math.sqrt(variance);
    }
}
