package com.faforever.server.matchmaker.algorithm;

import java.util.stream.Stream;

public record Match(
        Team teamA,
        Team teamB
) {

    public Stream<Search> searches() {
        return Stream.concat(teamA.searches().stream(), teamB.searches().stream());
    }
}
