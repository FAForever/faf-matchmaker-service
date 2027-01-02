package com.faforever.server.party;

import com.faforever.server.party.dto.LeaderboardRating;
import com.faforever.server.party.dto.PartyMemberSetup;
import com.faforever.server.party.dto.PlayerName;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Set;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
class PartyMemberFactory {

    private static final ScopedValue<PartyMemberSetup> PARTY_MEMBER_SETUP = ScopedValue.newInstance();

    private final Instance<Party.Player> partyInstance;
    private final PartyMemberFactoryRepository partyMemberFactoryRepository;

    @Produces
    @Dependent
    static PartyMemberSetup partyMemberSetup() {
        return PARTY_MEMBER_SETUP.orElseThrow(() -> new IllegalStateException(
                "partyMemberSetup can only be injected while a party is being created"));
    }

    Party.Player create(int playerId) {
        PlayerName playerName = partyMemberFactoryRepository.loadPlayerName(playerId).orElseGet(() -> {
            // The lobby only opens sessions of existing players, so this only happens if one was deleted meanwhile
            LOG.warn("Player {} not found, naming them by their id", playerId);
            return new PlayerName(String.valueOf(playerId), null);
        });
        Set<LeaderboardRating> playerRatings = Set.copyOf(partyMemberFactoryRepository.loadPlayerRatings(playerId));
        PartyMemberSetup partyMemberSetup = new PartyMemberSetup(playerId, playerName, playerRatings);
        return ScopedValue.where(PARTY_MEMBER_SETUP, partyMemberSetup).call(partyInstance::get);
    }

    void destroy(Party.Player party) {
        partyInstance.destroy(party);
    }
}
