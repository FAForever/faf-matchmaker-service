package com.faforever.server.domain;

/// Names of the databases the service connects to.

public final class DataStores {

    /// The FAF database: the name of its datasource, Hibernate persistence unit and Jakarta Data store. The
    /// `'"faf-lobby"'` keys in `application.yml` configure it.
    public static final String FAF_LOBBY = "faf-lobby";

    /// The service's own PostgreSQL database for the snapshots of open parties and searches, whose schema this repository migrates
    /// with Flyway (`src/main/resources/db/matchmaker-snapshots`). The `'"matchmaker-snapshots"'` keys in `application.yml`
    /// configure it.
    public static final String MATCHMAKER_SNAPSHOTS = "matchmaker-snapshots";

    private DataStores() {
    }
}
