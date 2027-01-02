package com.faforever.server.party;

import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.message.client.Faction;
import com.faforever.server.message.client.PartyMessage;
import com.faforever.server.message.client.dto.PartyMember;
import com.faforever.server.message.service.OutboundLobbyMessage;
import com.faforever.server.party.dto.LeaderboardRating;
import com.faforever.server.party.dto.PartyMemberSetup;
import com.faforever.server.party.event.PartyEvent;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Event;
import lombok.AccessLevel;
import lombok.Getter;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Dependent
public class Party {

    private final int ownerId;

    private final Emitter<OutboundLobbyMessage<PartyMessage.Server>> partyEmitter;
    private final Event<PartyEvent> partyEvent;

    private final Set<Player> partyMembers = ConcurrentHashMap.newKeySet();
    private final Set<Integer> invitedPlayers = ConcurrentHashMap.newKeySet();
    private final Lock partyLock = new ReentrantLock();

    Party(PartyMemberSetup partyMemberSetup,
          @Channel("lobby-outbound") Emitter<OutboundLobbyMessage<PartyMessage.Server>> partyEmitter,
          Event<PartyEvent> partyEvent) {
        this.partyEmitter = partyEmitter;
        this.ownerId = partyMemberSetup.id();
        this.partyEvent = partyEvent;
    }

    public int getSize() {
        return withLock(partyMembers::size);
    }

    public Set<Integer> getMemberIds() {
        return withLock(() -> partyMembers.stream().map(Player::getId).collect(Collectors.toSet()));
    }

    @PreDestroy
    private void disband() {
        partyEvent.fire(new PartyEvent.Disband(this));
        Set.copyOf(partyMembers).forEach(Player::leaveParty);
    }

    private void removeMember(Player player) {
        withLock(() -> {
            if (partyMembers.remove(player)) {
                partyEvent.fire(new PartyEvent.RemoveMember(this, player.getId()));
                updateParty();
            }
        });
    }

    private void addMember(Player player) {
        withLock(() -> {
            if (partyMembers.add(player)) {
                partyEvent.fire(new PartyEvent.AddMember(this, player.getId()));
                updateParty();
            }
        });
    }

    boolean admit(Player player) {
        if (!invitedPlayers.remove(player.getId())) {
            return false;
        }
        player.updateParty(this);
        return true;
    }

    boolean isOwner(Player partyPlayer) {
        return ownerId == partyPlayer.getId();
    }

    void invite(int playerId) {
        withLock(() -> {
            invitedPlayers.add(playerId);
            partyEmitter.send(OutboundLobbyMessage.forPlayer(playerId, new PartyMessage.PartyInvite(ownerId)));
        });
    }

    private void updateParty() {
        Set<PartyMember> members = partyMembers.stream()
                                               .map(partyPlayer -> new PartyMember(partyPlayer.getId(),
                                                                                   partyPlayer.getFactions()))
                                               .collect(Collectors.toSet());
        PartyMessage.PartyInfo partyInfo = new PartyMessage.PartyInfo(ownerId, members);
        members.forEach(member -> partyEmitter.send(OutboundLobbyMessage.forPlayer(member.playerId(), partyInfo)));
    }

    private void withLock(Runnable action) {
        withLock(() -> {
            action.run();
            return null;
        });
    }

    private <T extends @Nullable Object> T withLock(Supplier<T> supplier) {
        partyLock.lock();
        try (MDCInterceptor.MDCScope _ = partyMdcScope()) {
            return supplier.get();
        } finally {
            partyLock.unlock();
        }
    }

    private MDCInterceptor.MDCScope partyMdcScope() {
        return MDCInterceptor.MDCScope.of(MDCInterceptor.PARTY_ID, String.valueOf(ownerId));
    }

    public Set<Party.Player> getPlayers() {
        return Set.copyOf(partyMembers);
    }

    @Dependent
    public static class Player {
        @Getter
        private final int id;
        /// The player's login
        @Getter
        private final String name;
        /// The tag of the player's clan, if they were in one when their first session registered
        @Getter
        private final @Nullable String clanTag;
        private volatile Set<Faction> factions = EnumSet.allOf(Faction.class);
        private final Map<Integer, LeaderboardRating> leaderboardRatings = new ConcurrentHashMap<>();
        // Both guarded by the player's monitor, so the primary session is always one of the sessions, if any
        private final Set<Long> sessionIds = new HashSet<>();
        private @Nullable Long primarySessionId;
        private final Party ownedParty;
        @Getter(AccessLevel.PACKAGE)
        private volatile Party activeParty;


        Player(PartyMemberSetup partyMemberSetup, Party party) {
            this.id = partyMemberSetup.id();
            this.name = partyMemberSetup.playerName().name();
            this.clanTag = partyMemberSetup.playerName().clanTag();
            this.ownedParty = party;
            this.activeParty = party;
            for (LeaderboardRating leaderboardRating : partyMemberSetup.leaderboardRatings()) {
                this.leaderboardRatings.put(leaderboardRating.leaderboardId(), leaderboardRating);
            }
        }

        @PreDestroy
        void leaveParty() {
            if (activeParty.isOwner(this)) {
                return;
            }

            Party previousParty = activeParty;
            previousParty.removeMember(this);
            activeParty = ownedParty;
            ownedParty.addMember(this);
        }

        private void updateParty(Party party) {
            Party previousParty = activeParty;
            previousParty.removeMember(this);
            activeParty = party;
            activeParty.addMember(this);
        }

        void setFactions(Collection<Faction> factions) {
            activeParty.withLock(() -> {
                if (!factions.isEmpty()) {
                    this.factions = EnumSet.copyOf(factions);
                }
                activeParty.updateParty();
            });
        }

        void applyRatedGame(int leaderboardId, double mean, double deviation) {
            leaderboardRatings.compute(leaderboardId, (_, current) -> new LeaderboardRating(leaderboardId,
                                                                                            current == null ?
                                                                                            1 :
                                                                                            current.totalGames() + 1,
                                                                                            mean,
                                                                                            deviation));
        }

        /// The player's first session becomes their primary session.
        synchronized void addSession(long sessionId) {
            sessionIds.add(sessionId);
            if (primarySessionId == null) {
                primarySessionId = sessionId;
            }
        }

        /// If it was the primary session, another of the player's sessions, if any, becomes the primary one.
        synchronized void removeSession(long sessionId) {
            sessionIds.remove(sessionId);
            if (Objects.equals(primarySessionId, sessionId)) {
                primarySessionId = sessionIds.stream().findAny().orElse(null);
            }
        }

        synchronized boolean hasAnySession() {
            return !sessionIds.isEmpty();
        }

        /// Makes the session, added if the player didn't have it yet, the one the player's games are launched in:
        /// the one they joined their party with, or as the party owner the one they last joined a queue with.
        synchronized void setPrimarySession(long sessionId) {
            sessionIds.add(sessionId);
            primarySessionId = sessionId;
        }

        /// The session the player's games are launched in, or null if they have no session.
        public synchronized @Nullable Long getPrimarySessionId() {
            return primarySessionId;
        }

        public @Nullable LeaderboardRating getRating(int leaderboardId) {
            return leaderboardRatings.get(leaderboardId);
        }

        public Set<Faction> getFactions() {
            return EnumSet.copyOf(factions);
        }
    }
}
