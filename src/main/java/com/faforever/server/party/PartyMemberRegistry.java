package com.faforever.server.party;

import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.interceptor.cdi.MDCPopulated;
import com.faforever.server.message.client.Faction;
import com.faforever.server.message.client.PartyMessage;
import com.faforever.server.message.service.InboundLobbyMessage;
import com.faforever.server.message.service.PlayerSessionState;
import com.faforever.server.message.service.RatingUpdate;
import com.faforever.server.micrometer.PlayerSessionStateResolver;
import io.micrometer.core.annotation.Timed;
import io.micrometer.core.aop.MeterTag;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import io.smallrye.reactive.messaging.annotations.Blocking;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.slf4j.MDC;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@ApplicationScoped
public class PartyMemberRegistry {

    private final PartyMemberFactory partyMemberFactory;
    private final Emitter<Map<String, String>> playerConnectionsRequestEmitter;

    private final PartyMemberRegistryRepository partyMemberRegistryRepository;

    private final InstantSource instantSource;

    @Getter(AccessLevel.PACKAGE)
    private final Map<Integer, Party.Player> partyMemberMap = new ConcurrentHashMap<>();
    @Getter(AccessLevel.PACKAGE)
    private final Map<Long, SessionDetails> sessionMap = new ConcurrentHashMap<>();
    private final PartyMetrics partyMetrics;

    PartyMemberRegistry(PartyMemberFactory partyMemberFactory,
                        @Channel("player-session-request") Emitter<Map<String, String>> playerConnectionsRequestEmitter,
                        PartyMemberRegistryRepository partyMemberRegistryRepository, InstantSource instantSource,
                        PartyMetrics partyMetrics) {
        this.partyMemberFactory = partyMemberFactory;
        this.playerConnectionsRequestEmitter = playerConnectionsRequestEmitter;
        this.partyMemberRegistryRepository = partyMemberRegistryRepository;
        this.instantSource = instantSource;
        this.partyMetrics = partyMetrics;
        partyMetrics.registerOnlinePlayers(partyMemberMap);
        partyMetrics.registerSessions(sessionMap);
    }

    @PostConstruct
    void registerExistingPlayers() {
        playerConnectionsRequestEmitter.send(Map.of());
    }

    @Incoming("player-session-state")
    @Timed(value = "faf.player.session.update", histogram = true)
    @MDCPopulated
    @RunOnVirtualThread
    void handlePlayerSessionStatus(@MeterTag(key = "state",
                                             resolver = PlayerSessionStateResolver.class) PlayerSessionState playerSessionStatus) {
        switch (playerSessionStatus.state()) {
            case PlayerSessionState.State.New(Duration secondsToExpiry) -> {
                registerPlayerSession(playerSessionStatus.sessionId(), playerSessionStatus.playerId(), secondsToExpiry);
                LOG.info("Registered new session");
            }

            case PlayerSessionState.State.Existing(Duration secondsToExpiry) ->
                    registerPlayerSession(playerSessionStatus.sessionId(), playerSessionStatus.playerId(),
                                          secondsToExpiry);
            case PlayerSessionState.State.Gone() -> unregisterSession(playerSessionStatus.sessionId());
        }
    }

    private void registerPlayerSession(long sessionId, int playerId, Duration secondsToExpiry) {
        LOG.trace("Registering session");
        SessionDetails sessionDetails = sessionMap.computeIfAbsent(sessionId, _ -> new SessionDetails(playerId,
                                                                                                      instantSource.instant()
                                                                                                                   .plus(secondsToExpiry)));
        if (sessionDetails.getPlayerId() != playerId) {
            throw new IllegalStateException(
                    "Session already has an existing player of id %d".formatted(sessionDetails.getPlayerId()));
        }
        sessionDetails.setExpirationTime(instantSource.instant().plus(secondsToExpiry));

        getOrCreatePartyMember(sessionId, playerId);
    }

    public Optional<Party> getPartyIfOwner(int playerId) {
        Party.Player player = partyMemberMap.computeIfAbsent(playerId, this::initializePlayer);
        Party party = player.getActiveParty();
        return party.isOwner(player) ? Optional.of(party) : Optional.empty();
    }

    /// Makes the session the player's primary session, the one their games are launched in.
    public void setPrimarySession(int playerId, long sessionId) {
        partyMemberMap.compute(playerId, (id, partyPlayer) -> {
            if (partyPlayer == null) {
                partyPlayer = initializePlayer(id);
            }
            partyPlayer.setPrimarySession(sessionId);
            return partyPlayer;
        });
    }

    private Party.Player getOrCreatePartyMember(long sessionId, int playerId) {
        return partyMemberMap.compute(playerId, (id, partyPlayer) -> {
            if (partyPlayer == null) {
                partyPlayer = initializePlayer(id);
            }
            partyPlayer.addSession(sessionId);
            return partyPlayer;
        });
    }

    private Party.Player initializePlayer(int playerId) {
        return partyMemberFactory.create(playerId);
    }

    private void unregisterSession(long sessionId) {
        LOG.info("Removing session");
        SessionDetails sessionDetails = sessionMap.remove(sessionId);
        if (sessionDetails == null) {
            LOG.warn("No player associated with session");
            return;
        }

        partyMemberMap.computeIfPresent(sessionDetails.getPlayerId(), (_, player) -> {
            player.removeSession(sessionId);
            if (player.hasAnySession()) {
                return player;
            }

            partyMemberFactory.destroy(player);
            return null;
        });


    }

    @Scheduled(every = "1m", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Timed(value = "faf.player.session.remove", histogram = true)
    @RunOnVirtualThread
    void removeExpiredSessions() {
        Instant evaluationTime = instantSource.instant();

        Set<Long> expiredSessionIds = sessionMap.entrySet()
                                                .stream()
                                                .filter(entry -> evaluationTime.isAfter(
                                                        entry.getValue().getExpirationTime()))
                                                .map(Map.Entry::getKey)
                                                .collect(Collectors.toSet());
        if (expiredSessionIds.isEmpty()) {
            LOG.debug("No expired sessions found");
            return;
        }

        LOG.info("Removing {} expired sessions", expiredSessionIds.size());
        expiredSessionIds.forEach(expiredSessionId -> {
            MDC.put(MDCInterceptor.SESSION_ID, String.valueOf(expiredSessionId));
            SessionDetails sessionDetails = sessionMap.get(expiredSessionId);
            if (sessionDetails != null) {
                MDC.put(MDCInterceptor.PLAYER_ID, String.valueOf(sessionDetails.getPlayerId()));
            }

            unregisterSession(expiredSessionId);

            MDC.remove(MDCInterceptor.SESSION_ID);
            MDC.remove(MDCInterceptor.PLAYER_ID);
        });
    }

    // Blocking rather than on a virtual thread: the messages are handled one at a time in arrival order, so a player's
    // later rating isn't overwritten by an earlier one.
    @Incoming("rating-updates")
    @Timed(value = "faf.player.leaderboard.update", histogram = true)
    @MDCPopulated
    @Blocking
    void handleRatingUpdate(RatingUpdate ratingUpdate) {
        if (!partyMemberMap.containsKey(ratingUpdate.playerId())) {
            return;
        }

        Integer leaderboardId = partyMemberRegistryRepository.loadLeaderboardId(
                ratingUpdate.leaderboardTechnicalName());
        if (leaderboardId == null) {
            LOG.warn("Ignoring rating update for unknown leaderboard {}", ratingUpdate.leaderboardTechnicalName());
            return;
        }

        LOG.debug("Updating {} rating after game id {}", ratingUpdate.leaderboardTechnicalName(),
                  ratingUpdate.gameId());
        partyMemberMap.computeIfPresent(ratingUpdate.playerId(), (_, player) -> {
            player.applyRatedGame(leaderboardId, ratingUpdate.newRatingMean(), ratingUpdate.newRatingDeviation());
            return player;
        });
    }

    @AllArgsConstructor
    @Setter
    @Getter
    static class SessionDetails {
        private final int playerId;
        private Instant expirationTime;
    }

    @Incoming("party-inbound")
    void handlePartyMessage(InboundLobbyMessage<PartyMessage.Client> message) {
        Party.Player player = getOrCreatePartyMember(message.sessionId(), message.playerId());
        switch (message.message()) {
            case PartyMessage.LeavePartyRequest _ -> player.leaveParty();
            case PartyMessage.KickPlayerFromPartyRequest(_, int kickedPlayerId) -> {
                Party party = player.getActiveParty();
                if (!party.isOwner(player)) {
                    LOG.warn("Request to kick player {} from non party owner {}", kickedPlayerId, message.playerId());
                    return;
                }

                Party.Player kickedPlayer = partyMemberMap.get(kickedPlayerId);
                if (kickedPlayer == null) {
                    LOG.warn("Kicked player {} no longer present", kickedPlayerId);
                    return;
                }

                if (party != kickedPlayer.getActiveParty()) {
                    LOG.warn("Kicked player {} not a member of party", kickedPlayerId);
                    return;
                }

                kickedPlayer.leaveParty();
            }
            case PartyMessage.AcceptInviteToPartyRequest(_, int senderId) -> {
                Party.Player senderPlayer = partyMemberMap.get(senderId);
                if (senderPlayer == null) {
                    LOG.warn("Inviting player {} no longer present", senderId);
                    return;
                }
                Party party = senderPlayer.getActiveParty();
                if (!party.isOwner(senderPlayer)) {
                    LOG.warn("Inviting player {} no longer owner of their active party", player.getId());
                    return;
                }

                if (!party.admit(player)) {
                    LOG.warn("Player was not invited {} to party", player.getId());
                    return;
                }
                player.setPrimarySession(message.sessionId());
            }
            case PartyMessage.InviteToPartyRequest(_, int recipientId) -> {
                Party party = player.getActiveParty();
                if (!party.isOwner(player)) {
                    LOG.warn("Inviting player {} is not owner of their active party", player.getId());
                    return;
                }

                if (partyMemberRegistryRepository.isPlayerFoe(player.getId(), recipientId)) {
                    LOG.info("Inviting player {} is foed by recipient player {}", player.getId(), recipientId);
                    return;
                }

                party.invite(recipientId);
            }
            case PartyMessage.SelectPartyFactionsRequest(_, Set<Faction> factions) -> player.setFactions(factions);
            case PartyMessage.UnreadyPartyRequest(_), PartyMessage.ReadyPartyRequest(_) -> {}
        }
    }

    @Scheduled(every = "15s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @RunOnVirtualThread
    void updatePartyMultiGauge() {
        Set<Party> parties = partyMemberMap.values()
                                           .stream()
                                           .map(Party.Player::getActiveParty)
                                           .collect(Collectors.toSet());
        partyMetrics.updatePartySizes(parties);
    }
}
