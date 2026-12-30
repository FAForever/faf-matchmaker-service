package com.faforever.server.party;

import com.faforever.server.testutil.ManualInstantSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class PartyMetricsTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private SimpleMeterRegistry meterRegistry;
    private PartyMetrics partyMetrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        partyMetrics = new PartyMetrics(meterRegistry, new ManualInstantSource(NOW));
    }

    private double gauge(String name, String state) {
        return meterRegistry.get(name).tag("state", state).gauge().value();
    }

    @Test
    void testOnlinePlayersGauge() {
        partyMetrics.registerOnlinePlayers(Map.of(1, mock(Party.Player.class), 2, mock(Party.Player.class)));

        assertEquals(2, gauge("faf.players", "online"));
    }

    @Test
    void testSessionGaugesCountOnlineAndExpiredSessions() {
        partyMetrics.registerSessions(
                Map.of(1L, new PartyMemberRegistry.SessionDetails(1, NOW.plus(Duration.ofMinutes(1))), 2L,
                       new PartyMemberRegistry.SessionDetails(2, NOW.minus(Duration.ofMinutes(1))), 3L,
                       new PartyMemberRegistry.SessionDetails(3, NOW.minus(Duration.ofMinutes(2)))));

        assertEquals(3, gauge("faf.sessions", "online"));
        assertEquals(2, gauge("faf.sessions", "expired"));
    }
}
