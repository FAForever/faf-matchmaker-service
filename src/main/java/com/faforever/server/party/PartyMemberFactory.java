package com.faforever.server.party;

import com.faforever.server.party.dto.PartyMemberSetup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor
class PartyMemberFactory {

    private static final ScopedValue<PartyMemberSetup> PARTY_MEMBER_SETUP = ScopedValue.newInstance();

    private final Instance<Party.Player> partyInstance;

    @Produces
    @Dependent
    static PartyMemberSetup partyMemberSetup() {
        return PARTY_MEMBER_SETUP.orElseThrow(
                () -> new IllegalStateException("partyMemberSetup can only be injected while a party is being created"));
    }

    Party.Player create(int ownerId) {
        PartyMemberSetup partyMemberSetup = new PartyMemberSetup(ownerId);
        return ScopedValue.where(PARTY_MEMBER_SETUP, partyMemberSetup).call(partyInstance::get);
    }

    void destroy(Party.Player party) {
        partyInstance.destroy(party);
    }
}
