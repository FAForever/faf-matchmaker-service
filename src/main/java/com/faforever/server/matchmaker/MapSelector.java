package com.faforever.server.matchmaker;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.matchmaker.dto.MapParams;
import com.faforever.server.matchmaker.dto.MapPoolMap;
import com.faforever.server.matchmaker.dto.QueueMapPool;
import com.faforever.server.matchmaker.dto.SearchRating;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.binary.Base32;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Random;
import java.util.SequencedMap;
import java.util.random.RandomGenerator;
import java.util.stream.DoubleStream;

/// Chooses the map of a matchmaker game, ported from the Python server's `MapPool`.
///
/// The map pool is picked by the players' ratings. Every map is as likely as its weight, except that the weight of
/// maps the players recently played moves to maps they didn't play.
@Slf4j
@ApplicationScoped
class MapSelector {

    /// Configured like the map generator's `GeneratedMapNameEncoder`, so it can read the names back.
    private static final Base32 BASE32 = Base32.builder().setLineLength(0).setPadding((byte) '=').get();

    private final MatchmakerProperties.Maps properties;
    private final JsonMapper jsonMapper;
    private final RandomGenerator random;

    @Inject
    MapSelector(MatchmakerProperties properties, JsonMapper jsonMapper) {
        this(properties, jsonMapper, new Random());
    }

    /// @param random chooses the map and the seeds of generated maps
    MapSelector(MatchmakerProperties properties, JsonMapper jsonMapper, RandomGenerator random) {
        this.properties = properties.maps();
        this.jsonMapper = jsonMapper;
        this.random = random;
    }

    /// The rating a game's map pool is picked by, from the ratings of its players.
    double mapPoolRating(Collection<SearchRating> ratings) {
        DoubleStream displayedRatings = ratings.stream().mapToDouble(SearchRating::displayedRating);
        OptionalDouble rating = switch (properties.mapPoolRating()) {
            case MEAN -> displayedRatings.average();
            case MIN -> displayedRatings.min();
            case MAX -> displayedRatings.max();
        };
        return rating.orElseThrow();
    }

    /// The first of the queue's map pools whose rating bounds cover `rating`.
    static Optional<QueueMapPool> mapPoolFor(List<QueueMapPool> mapPools, double rating) {
        return mapPools.stream().filter(mapPool -> mapPool.covers(rating)).findFirst();
    }

    /// @param playedMapVersionIds the map versions of the players' recent games, once per player and game
    /// @return the folder name of the chosen map, or empty if the pool has no map that can be chosen
    Optional<String> chooseMap(QueueMapPool mapPool, Collection<Integer> playedMapVersionIds) {
        List<MapPoolMap> maps = new ArrayList<>();
        Map<Integer, MapParams> generatorParams = new HashMap<>();
        for (MapPoolMap map : mapPool.maps()) {
            switch (map) {
                case MapPoolMap.Uploaded _ -> maps.add(map);
                case MapPoolMap.Generated generated -> readParams(mapPool, generated).ifPresent(params -> {
                    generatorParams.put(generated.mapPoolMapVersionId(), params);
                    maps.add(map);
                });
            }
        }

        // The Python server keys the maps by map version id, so only uploaded maps count as played
        Map<Integer, Integer> mapPoolMapVersionIdsByMapVersionId = new LinkedHashMap<>();
        for (MapPoolMap map : maps) {
            if (map instanceof MapPoolMap.Uploaded uploaded) {
                mapPoolMapVersionIdsByMapVersionId.put(uploaded.mapVersionId(), uploaded.mapPoolMapVersionId());
            }
        }
        List<Integer> playedMapPoolMapVersionIds = playedMapVersionIds.stream()
                                                                      .map(mapPoolMapVersionIdsByMapVersionId::get)
                                                                      .filter(Objects::nonNull)
                                                                      .toList();

        // Every map starts out equally likely; the Python server's veto weights would go here
        SequencedMap<Integer, Double> initialWeights = new LinkedHashMap<>();
        maps.forEach(map -> initialWeights.put(map.mapPoolMapVersionId(), 1.0));
        Map<Integer, Double> adjustedWeights = adjustForRepetition(initialWeights, playedMapPoolMapVersionIds,
                                                                   properties.antiRepetitionWeightBaseThresholds(),
                                                                   properties.antiRepetitionRepeatCountsFactor());
        LOG.debug("Map weights adjusted for the played maps {}: {}", playedMapPoolMapVersionIds, adjustedWeights);

        double[] weights = maps.stream()
                               .mapToDouble(map -> adjustedWeights.getOrDefault(map.mapPoolMapVersionId(), 0.0)
                                                   * map.weight())
                               .toArray();

        return weightedIndex(weights).map(index -> switch (maps.get(index)) {
            case MapPoolMap.Uploaded uploaded -> uploaded.folderName();
            case MapPoolMap.Generated generated -> switch (Objects.requireNonNull(
                    generatorParams.get(generated.mapPoolMapVersionId()))) {
                case MapParams.Neroxis neroxis -> neroxisFolderName(neroxis);
            };
        });
    }

    /// Like the Python server, which leaves such maps out of the pool, a map whose parameters can't be read is never
    /// chosen.
    private Optional<MapParams> readParams(QueueMapPool mapPool, MapPoolMap.Generated map) {
        try {
            return Optional.of(jsonMapper.readValue(map.params(), MapParams.class));
        } catch (JacksonException e) {
            LOG.warn("Ignoring map {} of map pool {}, unable to read its parameters '{}'", map.mapPoolMapVersionId(),
                     mapPool.mapPoolId(), map.params(), e);
            return Optional.empty();
        }
    }

    /// @return empty if no weight is positive
    private Optional<Integer> weightedIndex(double[] weights) {
        double total = DoubleStream.of(weights).sum();
        if (!(total > 0)) {
            return Optional.empty();
        }

        double target = random.nextDouble(total);
        for (int i = 0; i < weights.length; i++) {
            target -= weights[i];
            if (target < 0) {
                return Optional.of(i);
            }
        }
        // Only reached through rounding, so take the last map that can be chosen
        for (int i = weights.length - 1; ; i--) {
            if (weights[i] > 0) {
                return Optional.of(i);
            }
        }
    }

    /// Moves the weight of played maps to maps that weren't played, or failing that to maps played less often, in
    /// proportion to their weights. Only maps weighted at least a threshold share of the played map's weight receive
    /// any, so the players' preferences between maps are kept.
    ///
    /// @param initialWeights         by map pool map version id, in the order of the pool
    /// @param playedMapIds              the played map pool map version ids, once per player and game
    /// @param baseThresholds         the shares tried in turn for maps that weren't played
    /// @param repeatFactor           below 1, how much further the thresholds drop for maps played more often
    /// @return the weights of the maps with a positive initial weight
    static Map<Integer, Double> adjustForRepetition(SequencedMap<Integer, Double> initialWeights,
                                                    List<Integer> playedMapIds, List<Double> baseThresholds,
                                                    double repeatFactor) {
        SequencedMap<Integer, Double> nonZeroWeights = new LinkedHashMap<>();
        initialWeights.forEach((id, weight) -> {
            if (weight > 0) {
                nonZeroWeights.put(id, weight);
            }
        });

        // In order of first play, so the most played maps come first and ties keep that order, as in Python's Counter
        Map<Integer, Integer> repetitionCounts = new HashMap<>();
        playedMapIds.stream()
                    .filter(nonZeroWeights::containsKey)
                    .forEach(id -> repetitionCounts.merge(id, 1, Integer::sum));
        List<Map.Entry<Integer, Integer>> mostPlayedFirst = new ArrayList<>(repetitionCounts.entrySet());
        mostPlayedFirst.sort(Map.Entry.<Integer, Integer>comparingByValue().reversed());

        Map<Integer, Double> adjustedWeights = new LinkedHashMap<>(nonZeroWeights);
        for (Map.Entry<Integer, Integer> entry : mostPlayedFirst) {
            int mapId = entry.getKey();
            int repetitions = entry.getValue();
            double currentWeight = Objects.requireNonNull(nonZeroWeights.get(mapId));
            List<Integer> targets = notRepeatedTargets(nonZeroWeights, repetitionCounts, currentWeight, repetitions,
                                                       baseThresholds, repeatFactor);
            if (targets.isEmpty()) {
                targets = repeatedTargets(nonZeroWeights, repetitionCounts, currentWeight, repetitions, repeatFactor);
            }
            if (!targets.isEmpty()) {
                transferProportionally(adjustedWeights, nonZeroWeights, mapId, targets);
            }
        }
        return adjustedWeights;
    }

    private static List<Integer> notRepeatedTargets(Map<Integer, Double> nonZeroWeights,
                                                    Map<Integer, Integer> repetitionCounts, double currentWeight,
                                                    int repetitions, List<Double> baseThresholds,
                                                    double repeatFactor) {
        List<Double> thresholds = new ArrayList<>(baseThresholds);
        double factor = Math.pow(repeatFactor, repetitions - 1);
        if (factor < 1) {
            // The more often a map was played, the less alike its replacement has to be
            double lowestBase = baseThresholds.getLast();
            baseThresholds.stream()
                          .map(threshold -> threshold * factor)
                          .filter(threshold -> threshold < lowestBase)
                          .forEach(thresholds::add);
        }

        for (double threshold : thresholds) {
            List<Integer> targets = nonZeroWeights.entrySet()
                                                  .stream()
                                                  .filter(target -> !repetitionCounts.containsKey(target.getKey())
                                                                    && target.getValue()
                                                                       >= threshold * currentWeight)
                                                  .map(Map.Entry::getKey)
                                                  .toList();
            if (!targets.isEmpty()) {
                return targets;
            }
        }
        return List.of();
    }

    private static List<Integer> repeatedTargets(Map<Integer, Double> nonZeroWeights,
                                                 Map<Integer, Integer> repetitionCounts, double currentWeight,
                                                 int repetitions, double repeatFactor) {
        return nonZeroWeights.entrySet().stream().filter(target -> {
            int targetRepetitions = repetitionCounts.getOrDefault(target.getKey(), 0);
            return targetRepetitions > 0
                   && targetRepetitions < repetitions
                   && target.getValue() >= Math.pow(repeatFactor, repetitions - targetRepetitions) * currentWeight;
        }).map(Map.Entry::getKey).toList();
    }

    private static void transferProportionally(Map<Integer, Double> adjustedWeights,
                                               Map<Integer, Double> nonZeroWeights, int fromId, List<Integer> toIds) {
        double transferred = Objects.requireNonNull(adjustedWeights.put(fromId, 0.0));
        double weightSum = toIds.stream().mapToDouble(id -> Objects.requireNonNull(nonZeroWeights.get(id))).sum();
        toIds.forEach(id -> adjustedWeights.merge(id, Objects.requireNonNull(nonZeroWeights.get(id)) / weightSum
                                                      * transferred, Double::sum));
    }

    /// The folder name the Neroxis map generator recognizes: the generator version, a random seed and the options,
    /// the latter two base32 encoded.
    private String neroxisFolderName(MapParams.Neroxis map) {
        byte[] seed = new byte[Long.BYTES];
        random.nextBytes(seed);
        byte[] options = {(byte) map.spawns(), (byte) (map.size() / 64)};
        return "neroxis_map_generator_%s_%s_%s".formatted(map.version(), base32(seed), base32(options));
    }

    /// Lower case base32 without padding, as the map generator encodes the parts of its map names.
    static String base32(byte[] bytes) {
        return BASE32.encodeAsString(bytes).replace("=", "").toLowerCase(Locale.ROOT);
    }
}
