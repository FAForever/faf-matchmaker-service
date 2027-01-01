package com.faforever.server.party;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.InstantSource;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/// The meter registry only holds the registered maps weakly, so the caller must keep a reference to each.
@ApplicationScoped
class PartyMetrics {

    private final MeterRegistry meterRegistry;
    private final InstantSource instantSource;
    private final MultiGauge activePartiesGauge;

    PartyMetrics(MeterRegistry meterRegistry, InstantSource instantSource) {
        this.meterRegistry = meterRegistry;
        this.instantSource = instantSource;
        this.activePartiesGauge = MultiGauge.builder("faf.parties.active").register(meterRegistry);
    }

    void registerOnlinePlayers(Map<Integer, Party.Player> players) {
        meterRegistry.gaugeMapSize("faf.players", Tags.of("state", "online"), players);
    }

    void registerSessions(Map<Long, PartyMemberRegistry.SessionDetails> sessions) {
        meterRegistry.gaugeMapSize("faf.sessions", Tags.of("state", "online"), sessions);
        Gauge.builder("faf.sessions", sessions, sessionMap -> sessionMap.values()
                                                                        .stream()
                                                                        .filter(session -> instantSource.instant()
                                                                                                        .isAfter(
                                                                                                                session.getExpirationTime()))
                                                                        .count())
             .tag("state", "expired")
             .register(meterRegistry);
    }

    /// Rows of combinations that no longer have a game are removed rather than left at their last value.
    void updatePartySizes(Collection<Party> parties) {
        List<MultiGauge.Row<Number>> rows = parties.stream()
                                                   .map(Party::getSize)
                                                   .collect(Collectors.groupingBy(Function.identity(),
                                                                                  Collectors.counting()))
                                                   .entrySet()
                                                   .stream()
                                                   .map(entry -> MultiGauge.Row.of(
                                                           Tags.of("size", Integer.toString(entry.getKey())),
                                                           entry.getValue()))
                                                   .toList();
        activePartiesGauge.register(rows, true);
    }
}
