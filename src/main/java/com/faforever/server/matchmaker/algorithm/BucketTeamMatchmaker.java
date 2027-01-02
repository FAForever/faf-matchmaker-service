package com.faforever.server.matchmaker.algorithm;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/// Team matchmaker ported from the Python server's `BucketTeamMatchmaker`, which the [TeamMatchmaker] replaced there.
///
/// It first groups the searches into teams of `teamSize` players, then pairs the teams with [StableMarriage].
/// Searches that already fill a team are a team on their own. If the rest are all single players, they are put into
/// buckets of similar rating and teams are formed within each bucket, balanced so that no team of a game is clearly
/// favoured; the leftovers form teams across buckets. Otherwise the parties are combined into full teams without any
/// balancing, as a last resort.
@Slf4j
@ApplicationScoped
class BucketTeamMatchmaker implements Matchmaker {

    /// Single players within this rating of a bucket's pivot go in its bucket.
    private static final double BUCKET_RATING_RANGE = 100;

    private final StableMarriage stableMarriage;
    private final RandomGenerator random;

    @Inject
    BucketTeamMatchmaker(StableMarriage stableMarriage) {
        // Random is thread safe, unlike most RandomGenerators
        this(stableMarriage, new SplittableRandom());
    }

    /// @param random picks the bucket pivots and which single players of a bucket form teams there
    BucketTeamMatchmaker(StableMarriage stableMarriage, RandomGenerator random) {
        this.stableMarriage = stableMarriage;
        this.random = random;
    }

    /// A single player's search and the average mean it is bucketed by.
    record RatedSearch(
            Search search,
            double mean
    ) {}

    /// @param teams       teams of exactly the team size
    /// @param withoutTeam the searches that couldn't be put into a team
    record TeamsResult(
            List<Team> teams,
            List<Search> withoutTeam
    ) {}

    @Override
    public MatchmakerResult find(Collection<Search> searches, int teamSize, int leaderboardId) {
        List<Team> teams = new ArrayList<>();
        List<Search> needTeam = new ArrayList<>();
        for (Search search : searches) {
            if (search.size() == teamSize) {
                teams.add(new Team(List.of(search)));
            } else {
                needTeam.add(search);
            }
        }

        TeamsResult formed = needTeam.stream().allMatch(search -> search.size() == 1) ?
                             makeTeamsFromSingles(needTeam, teamSize) :
                             makeTeams(needTeam, teamSize);
        teams.addAll(formed.teams());

        StableMarriage.Result result = stableMarriage.match(teams);
        List<Search> unmatched = new ArrayList<>();
        result.unmatched().forEach(team -> unmatched.addAll(team.searches()));
        unmatched.addAll(formed.withoutTeam());
        return new MatchmakerResult(result.matches(), unmatched);
    }

    /// Forms teams from single players. Within a bucket of similarly rated players it forms as many games' worth of
    /// teams as it can, so similar players play together; the rest, sorted by rating, are distributed over teams so
    /// that similar players play against each other instead.
    TeamsResult makeTeamsFromSingles(List<Search> searches, int teamSize) {
        List<Team> teams = new ArrayList<>();
        List<RatedSearch> remaining = new ArrayList<>();
        for (List<RatedSearch> bucket : makeBuckets(searches)) {
            // Always an even number of teams, so they can play each other
            int players = bucket.size() / (teamSize * 2) * teamSize * 2;
            List<RatedSearch> selected = sample(bucket, players);
            Set<RatedSearch> selectedSet = new HashSet<>(selected);
            bucket.stream().filter(rated -> !selectedSet.contains(rated)).forEach(remaining::add);
            selected.sort(Comparator.comparingDouble(RatedSearch::mean));
            teams.addAll(distribute(selected, teamSize));
        }

        remaining.sort(Comparator.comparingDouble(RatedSearch::mean));
        while (remaining.size() >= teamSize) {
            int taken;
            if (remaining.size() >= teamSize * 2) {
                taken = teamSize * 2;
                teams.addAll(distribute(remaining.subList(0, taken), teamSize));
            } else {
                taken = teamSize;
                teams.add(new Team(remaining.subList(0, taken).stream().map(RatedSearch::search).toList()));
            }
            remaining = new ArrayList<>(remaining.subList(taken, remaining.size()));
        }
        return new TeamsResult(teams, remaining.stream().map(RatedSearch::search).toList());
    }

    /// Groups the single players by similar rating: a random player's bucket takes every player within
    /// [#BUCKET_RATING_RANGE] of it, until every player is in a bucket.
    List<List<RatedSearch>> makeBuckets(List<Search> searches) {
        List<RatedSearch> remaining = searches.stream()
                                              .map(search -> new RatedSearch(search, stableMarriage.averageMean(
                                                      new Team(List.of(search)))))
                                              .toList();
        List<List<RatedSearch>> buckets = new ArrayList<>();
        while (!remaining.isEmpty()) {
            double pivotMean = remaining.get(random.nextInt(remaining.size())).mean();
            List<RatedSearch> bucket = new ArrayList<>();
            List<RatedSearch> notBucket = new ArrayList<>();
            for (RatedSearch rated : remaining) {
                if (Math.abs(rated.mean() - pivotMean) <= BUCKET_RATING_RANGE) {
                    bucket.add(rated);
                } else {
                    notBucket.add(rated);
                }
            }
            buckets.add(bucket);
            remaining = notBucket;
        }
        return buckets;
    }

    private List<RatedSearch> sample(List<RatedSearch> population, int count) {
        List<RatedSearch> shuffled = new ArrayList<>(population);
        Collections.shuffle(shuffled, random);
        return new ArrayList<>(shuffled.subList(0, count));
    }

    /// Distributes players sorted by rating over teams so that no team is clearly favoured. For example, players
    /// 1 to 4 form the teams (1, 4) and (2, 3): one team gets the best and the worst player, the other the two in the
    /// middle.
    static List<Team> distribute(List<RatedSearch> sorted, int teamSize) {
        int teamCount = sorted.size() / teamSize;
        List<List<Search>> teams = new ArrayList<>();
        for (int i = 0; i < teamCount; i++) {
            teams.add(new ArrayList<>());
        }

        int half = sorted.size() / 2;
        List<RatedSearch> secondHalf = sorted.subList(half, sorted.size());
        int rotation = half / 2;
        List<RatedSearch> rotated = new ArrayList<>(sorted.subList(0, half));
        rotated.addAll(secondHalf.subList(rotation, secondHalf.size()));
        rotated.addAll(secondHalf.subList(0, rotation));
        for (int i = 0; i < rotated.size(); i++) {
            teams.get(i % teamCount).add(rotated.get(i).search());
        }
        return teams.stream().map(Team::new).toList();
    }

    /// Combines parties into as many full teams as it can, without balancing them, as a last resort.
    TeamsResult makeTeams(List<Search> searches, int teamSize) {
        // Insertion ordered where the Python server pops from unordered sets, so the teams don't vary between runs
        Map<Integer, SequencedSet<Search>> searchesBySize = new LinkedHashMap<>();
        searches.forEach(
                search -> searchesBySize.computeIfAbsent(search.size(), _ -> new LinkedHashSet<>()).add(search));

        List<Team> teams = new ArrayList<>();
        for (Search search : searches) {
            if (search.size() <= teamSize) {
                makeTeamForSearch(search, searchesBySize, teamSize).ifPresent(teams::add);
            }
        }
        List<Search> withoutTeam = searchesBySize.values().stream().flatMap(Collection::stream).toList();
        return new TeamsResult(teams, withoutTeam);
    }

    /// Completes a team with `search` from the still unused searches, filling the missing players with the largest
    /// parties that fit. If the team can't be completed, its searches go back to be used for other teams.
    private static Optional<Team> makeTeamForSearch(Search search, Map<Integer, SequencedSet<Search>> searchesBySize,
                                                    int teamSize) {
        SequencedSet<Search> sameSize = searchesBySize.get(search.size());
        if (sameSize == null || !sameSize.remove(search)) {
            // Already used to complete another team
            return Optional.empty();
        }

        List<Search> members = new ArrayList<>(List.of(search));
        int playersNeeded = teamSize - search.size();
        int trySize = playersNeeded;
        while (playersNeeded > 0) {
            if (trySize == 0) {
                members.forEach(member -> searchesBySize.computeIfAbsent(member.size(), _ -> new LinkedHashSet<>())
                                                        .add(member));
                return Optional.empty();
            }

            SequencedSet<Search> candidates = searchesBySize.get(trySize);
            if (candidates == null || candidates.isEmpty()) {
                trySize--;
                continue;
            }
            Iterator<Search> iterator = candidates.iterator();
            members.add(iterator.next());
            iterator.remove();
            playersNeeded -= trySize;
            trySize = playersNeeded;
        }
        return Optional.of(new Team(members));
    }
}
