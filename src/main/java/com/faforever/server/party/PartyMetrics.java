package com.faforever.server.party;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.InstantSource;
import java.util.Map;

/// The meter registry only holds the registered maps weakly, so the caller must keep a reference to each.
@ApplicationScoped
class PartyMetrics {

    private final MeterRegistry meterRegistry;
    private final InstantSource instantSource;

    PartyMetrics(MeterRegistry meterRegistry, InstantSource instantSource) {
        this.meterRegistry = meterRegistry;
        this.instantSource = instantSource;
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
}
