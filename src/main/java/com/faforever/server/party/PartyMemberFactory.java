package com.faforever.server.party;

import com.faforever.server.party.dto.LeaderboardRating;
import com.faforever.server.party.dto.PartyMemberSetup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import lombok.RequiredArgsConstructor;

import java.util.Set;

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
        Set<LeaderboardRating> playerRatings = Set.copyOf(partyMemberFactoryRepository.loadPlayerRatings(playerId));
        PartyMemberSetup partyMemberSetup = new PartyMemberSetup(playerId, playerRatings);
        return ScopedValue.where(PARTY_MEMBER_SETUP, partyMemberSetup).call(partyInstance::get);
    }

    void destroy(Party.Player party) {
        partyInstance.destroy(party);
    }
}
