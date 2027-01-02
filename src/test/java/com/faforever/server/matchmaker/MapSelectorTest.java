package com.faforever.server.matchmaker;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.matchmaker.dto.MapPoolMap;
import com.faforever.server.matchmaker.dto.QueueMapPool;
import com.faforever.server.matchmaker.dto.SearchRating;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.SequencedMap;
import java.util.stream.IntStream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class MapSelectorTest {

    private static final List<Double> BASE_THRESHOLDS = List.of(0.75, 0.5);
    private static final double REPEAT_FACTOR = 0.8;

    private final MatchmakerProperties properties = mock();
    private final MatchmakerProperties.Maps mapProperties = mock();
    private MapSelector mapSelector;

    @Inject
    JsonMapper jsonMapper;

    @BeforeEach
    void setUp() {
        when(properties.maps()).thenReturn(mapProperties);
        when(mapProperties.mapPoolRating()).thenReturn(MatchmakerProperties.MapPoolRating.MEAN);
        when(mapProperties.antiRepetitionWeightBaseThresholds()).thenReturn(BASE_THRESHOLDS);
        when(mapProperties.antiRepetitionRepeatCountsFactor()).thenReturn(REPEAT_FACTOR);
        mapSelector = new MapSelector(properties, jsonMapper, new Random(1));
    }

    private static SequencedMap<Integer, Double> weights(double... weights) {
        SequencedMap<Integer, Double> byId = new LinkedHashMap<>();
        for (int i = 0; i < weights.length; i++) {
            byId.put(i + 1, weights[i]);
        }
        return byId;
    }

    private static void assertWeights(Map<Integer, Double> actual, double... expected) {
        assertEquals(expected.length, actual.size(), actual::toString);
        for (int i = 0; i < expected.length; i++) {
            assertThat(actual.get(i + 1), closeTo(expected[i], 1e-9));
        }
    }

    private static MapPoolMap.Generated generated(int mapPoolMapVersionId, String params) {
        return new MapPoolMap.Generated(mapPoolMapVersionId, 1, params);
    }

    private static MapPoolMap.Uploaded uploaded(int mapPoolMapVersionId, int mapVersionId, String folderName) {
        return new MapPoolMap.Uploaded(mapPoolMapVersionId, 1, mapVersionId, folderName);
    }

    @Test
    void testMapPoolRatingFromDisplayedRatings() {
        List<SearchRating> ratings = List.of(new SearchRating(10, 800, 100), new SearchRating(10, 1800, 100));

        assertEquals(1000, mapSelector.mapPoolRating(ratings));

        when(mapProperties.mapPoolRating()).thenReturn(MatchmakerProperties.MapPoolRating.MIN);
        assertEquals(500, mapSelector.mapPoolRating(ratings));

        when(mapProperties.mapPoolRating()).thenReturn(MatchmakerProperties.MapPoolRating.MAX);
        assertEquals(1500, mapSelector.mapPoolRating(ratings));
    }

    @Test
    void testFirstMapPoolCoveringRating() {
        QueueMapPool low = new QueueMapPool(1, null, 800, List.of());
        QueueMapPool middle = new QueueMapPool(2, 800, 1600, List.of());
        QueueMapPool any = new QueueMapPool(3, null, null, List.of());
        List<QueueMapPool> mapPools = List.of(low, middle, any);

        assertEquals(Optional.of(low), MapSelector.mapPoolFor(mapPools, 800));
        assertEquals(Optional.of(middle), MapSelector.mapPoolFor(mapPools, 1600));
        assertEquals(Optional.of(any), MapSelector.mapPoolFor(mapPools, 1601));
        assertEquals(Optional.empty(), MapSelector.mapPoolFor(List.of(low, middle), 2000));
    }

    @Test
    void testNothingPlayedKeepsWeights() {
        assertWeights(MapSelector.adjustForRepetition(weights(1, 2, 0), List.of(), BASE_THRESHOLDS, REPEAT_FACTOR),
                      1, 2);
    }

    @Test
    void testPlayedMapWeightMovesToSimilarlyWeightedUnplayedMaps() {
        assertWeights(MapSelector.adjustForRepetition(weights(1, 1, 1), List.of(1), BASE_THRESHOLDS, REPEAT_FACTOR),
                      0, 1.5, 1.5);
    }

    @Test
    void testLowerThresholdTriedWhenNoMapIsSimilarlyWeighted() {
        assertWeights(MapSelector.adjustForRepetition(weights(1, 0.6, 0.2), List.of(1), BASE_THRESHOLDS,
                                                      REPEAT_FACTOR), 0, 1.6, 0.2);
    }

    @Test
    void testMapPlayedMoreOftenAcceptsLessSimilarReplacements() {
        // Played twice, so 0.8 * 0.5 = 0.4 of the weight is enough
        assertWeights(MapSelector.adjustForRepetition(weights(1, 0.45, 1), List.of(1, 1, 3), BASE_THRESHOLDS,
                                                      REPEAT_FACTOR), 0, 1.45, 1);
    }

    @Test
    void testWeightMovesToLessPlayedMapsWhenAllWerePlayed() {
        assertWeights(MapSelector.adjustForRepetition(weights(1, 1), List.of(1, 2, 1), BASE_THRESHOLDS,
                                                      REPEAT_FACTOR), 0, 2);
    }

    @Test
    void testPlayedMapIsNotChosen() {
        QueueMapPool mapPool = new QueueMapPool(1, null, null, List.of(uploaded(11, 21, "played"),
                                                                       uploaded(12, 22, "unplayed")));

        for (int i = 0; i < 100; i++) {
            assertEquals(Optional.of("unplayed"), mapSelector.chooseMap(mapPool, List.of(21, 99)));
        }
    }

    @Test
    void testMapsChosenByWeight() {
        QueueMapPool mapPool = new QueueMapPool(1, null, null, List.of(new MapPoolMap.Uploaded(11, 3, 21, "common"),
                                                                       new MapPoolMap.Uploaded(12, 1, 22, "rare")));

        long common = IntStream.range(0, 4000)
                               .mapToObj(_ -> mapSelector.chooseMap(mapPool, List.of()).orElseThrow())
                               .filter("common"::equals)
                               .count();

        assertThat((double) common, closeTo(3000, 150));
    }

    @Test
    void testGeneratedMapGetsRandomSeed() {
        QueueMapPool mapPool = new QueueMapPool(1, null, null, List.of(generated(11, """
                                                                                     {"type": "neroxis", "version": "1.8.5", "spawns": 2, "size": 512}""")));

        String folderName = mapSelector.chooseMap(mapPool, List.of()).orElseThrow();

        assertThat(folderName, matchesPattern("neroxis_map_generator_1\\.8\\.5_[a-z2-7]{13}_aiea"));
    }

    @Test
    void testGeneratedMapWithUnreadableParamsIsNotChosen() {
        QueueMapPool mapPool = new QueueMapPool(1, null, null, List.of(
                generated(11, """
                              {"type": "neroxis", "version": "1.8.5", "spawns": 2, "size": 500}"""),
                generated(12, """
                              {"type": "neroxis", "version": "1.8.5", "spawns": 3, "size": 512}"""),
                generated(13, """
                              {"type": "other", "version": "1.8.5", "spawns": 2, "size": 512}"""),
                generated(14, "not json"),
                uploaded(15, 25, "uploaded")));

        for (int i = 0; i < 100; i++) {
            assertEquals(Optional.of("uploaded"), mapSelector.chooseMap(mapPool, List.of()));
        }
    }

    @Test
    void testNoMapChosenWithoutPlayableMap() {
        QueueMapPool mapPool = new QueueMapPool(1, null, null, List.of(generated(11, "{}")));

        assertEquals(Optional.empty(), mapSelector.chooseMap(mapPool, List.of()));
    }

    @Test
    void testNoMapChosenFromEmptyMapPool() {
        assertEquals(Optional.empty(), mapSelector.chooseMap(new QueueMapPool(1, null, null, List.of()), List.of()));
    }

    @Test
    void testNoMapChosenWithoutPositiveWeight() {
        QueueMapPool mapPool = new QueueMapPool(1, null, null, List.of(new MapPoolMap.Uploaded(11, 0, 21, "map")));

        assertEquals(Optional.empty(), mapSelector.chooseMap(mapPool, List.of()));
    }

    @Test
    void testBase32() {
        assertEquals("", MapSelector.base32(new byte[0]));
        assertEquals("my", MapSelector.base32("f".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("mzxq", MapSelector.base32("fo".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("mzxw6ytboi", MapSelector.base32("foobar".getBytes(StandardCharsets.US_ASCII)));
    }
}
