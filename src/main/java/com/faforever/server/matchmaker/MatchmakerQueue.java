package com.faforever.server.matchmaker;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.matchmaker.algorithm.Match;
import com.faforever.server.matchmaker.algorithm.Matchmaker;
import com.faforever.server.matchmaker.algorithm.MatchmakerResult;
import com.faforever.server.matchmaker.algorithm.MatchmakerSelector;
import com.faforever.server.matchmaker.algorithm.Search;
import com.faforever.server.matchmaker.dto.Leaderboard;
import com.faforever.server.matchmaker.dto.QueueInfo;
import com.faforever.server.matchmaker.dto.SearchRating;
import com.faforever.server.matchmaker.event.MatchFoundEvent;
import com.faforever.server.matchmaker.event.QueueUpdateEvent;
import com.faforever.server.message.client.MatchmakerMessage;
import com.faforever.server.message.client.dto.MatchmakerQueueInfo;
import com.faforever.server.message.client.dto.MatchmakerState;
import com.faforever.server.message.service.OutboundLobbyMessage;
import com.faforever.server.party.Party;
import com.faforever.server.party.PartyMemberRegistry;
import com.faforever.server.party.dto.LeaderboardRating;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Event;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Slf4j
@Dependent
class MatchmakerQueue {

    private static final double INITIALIZER_DEVIATION_INCREASE = 150;
    private static final double MAX_INITIALIZED_DEVIATION = 250;

    private final QueueInfo queueInfo;

    private final Matchmaker matchmaker;

    private final Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> matchmakerEmitter;

    private final Event<QueueUpdateEvent> queueUpdateEvent;

    private final Event<MatchFoundEvent> matchFoundEvent;

    private final InstantSource instantSource;
    private final MatchLauncher matchLauncher;
    private final PlayerLocker playerLocker;
    private final PartyMemberRegistry partyMemberRegistry;
    private final ExecutorService potentialMatchExecutor;
    private final ExecutorService launchExecutor;
    private final ScheduledExecutorService popScheduler;
    private final Duration popInterval;
    private final Map<Party, Search> parties = new ConcurrentHashMap<>();
    private final Lock queueLock = new ReentrantLock();

    private final Set<Integer> launchingPlayerIds = ConcurrentHashMap.newKeySet();

    /// When the next pop is due, as the queue info tells the players
    private volatile Instant popTime;
    // Guarded by queueLock
    private @Nullable ScheduledFuture<?> nextPop;
    private boolean closed;
    /// The parties outside the queue last told they have a potential match. Only one round of simulations runs at a
    /// time, so only its completion changes it.
    private volatile Set<Party> potentialMatchParties = Set.of();
    /// The round of simulations still running, if any.
    private volatile @Nullable CompletableFuture<Void> potentialMatchRound;


    public MatchmakerQueue(QueueInfo queueInfo, @Channel(
                                   "lobby-outbound") Emitter<OutboundLobbyMessage<MatchmakerMessage.Server>> matchmakerEmitter,
                           Event<QueueUpdateEvent> queueUpdateEvent, Event<MatchFoundEvent> matchFoundEvent,
                           InstantSource instantSource, MatchmakerSelector matchmakerSelector,
                           MatchLauncher matchLauncher, PlayerLocker playerLocker,
                           PartyMemberRegistry partyMemberRegistry,
                           @PotentialMatchExecutor ExecutorService potentialMatchExecutor,
                           @MatchLaunchExecutor ExecutorService launchExecutor,
                           @QueuePopScheduler ScheduledExecutorService popScheduler,
                           MatchmakerProperties matchmakerProperties) {
        this.queueInfo = queueInfo;
        this.matchmakerEmitter = matchmakerEmitter;
        this.queueUpdateEvent = queueUpdateEvent;
        this.matchFoundEvent = matchFoundEvent;
        this.instantSource = instantSource;
        this.matchmaker = matchmakerSelector.select(queueInfo);
        this.matchLauncher = matchLauncher;
        this.playerLocker = playerLocker;
        this.partyMemberRegistry = partyMemberRegistry;
        this.potentialMatchExecutor = potentialMatchExecutor;
        this.launchExecutor = launchExecutor;
        this.popScheduler = popScheduler;
        this.popInterval = matchmakerProperties.popInterval();
        this.popTime = instantSource.instant();
    }

    @PostConstruct
    void startPops() {
        scheduleNextPop();
    }

    @PreDestroy
    void close() {
        withLock(() -> {
            closed = true;
            if (nextPop != null) {
                nextPop.cancel(false);
            }
        });
        parties.keySet().forEach(this::removeParty);
    }

    /// Runs the matchmaker, then schedules the next pop, so a pop never overlaps the one before and the time until the
    /// next can depend on how this one went.
    private void pop() {
        try (MDCInterceptor.MDCScope _ = queueMdcScope()) {
            findMatches();
            notifyPotentialMatches();
        } catch (RuntimeException e) {
            LOG.error("Unable to find matches", e);
        } finally {
            scheduleNextPop();
        }
    }

    private void scheduleNextPop() {
        withLock(() -> {
            if (closed) {
                return;
            }
            Duration delay = nextPopDelay();
            popTime = instantSource.instant().plus(delay);
            nextPop = popScheduler.schedule(this::pop, delay.toMillis(), TimeUnit.MILLISECONDS);
            sendUpdate();
        });
    }

    /// Fixed for now; the Python server adapts it to how fast players join the queue.
    private Duration nextPopDelay() {
        return popInterval;
    }

    private void findMatches() {
        List<Match> matches = withLock(() -> {
            MatchmakerResult matchmakerResult = matchmaker.find(parties.values(), queueInfo.teamSize(),
                                                                queueInfo.leaderboard().id());
            matchmakerResult.unmatched()
                            .forEach(search -> parties.put(search.party(),
                                                           new Search(search.party(), search.playerRatings(),
                                                                      1 + search.failedMatchingAttempts())));
            matchmakerResult.matches().stream().flatMap(Match::searches).map(Search::party).forEach(parties::remove);
            if (!matchmakerResult.matches().isEmpty()) {
                sendUpdate();
            }
            return matchmakerResult.matches();
        });

        matches.forEach(this::launch);
    }

    /// Tells the parties outside the queue whose potential match changed: whether the searches still waiting after
    /// this pop would match them if they joined. The simulations run on the [PotentialMatchExecutor], so the pop
    /// doesn't wait for them; a pop while the previous round still runs skips its own.
    private void notifyPotentialMatches() {
        CompletableFuture<Void> previousRound = potentialMatchRound;
        if (previousRound != null && !previousRound.isDone()) {
            LOG.debug("Skipping the potential matches, the previous simulations are still running");
            return;
        }

        List<Search> waitingSearches = withLock(() -> List.copyOf(parties.values()));
        potentialMatchRound = findPotentialMatches(waitingSearches).thenAccept(this::updatePotentialMatches)
                                                                   .exceptionally(this::logPotentialMatchFailure);
    }

    private @Nullable Void logPotentialMatchFailure(Throwable failure) {
        LOG.error("Unable to find the potential matches of queue {}", queueInfo.name(), failure);
        return null;
    }

    private void updatePotentialMatches(Set<Party> potentialMatches) {
        Set<Party> previousPotentialMatches = potentialMatchParties;
        potentialMatchParties = potentialMatches;
        potentialMatches.stream()
                        .filter(party -> !previousPotentialMatches.contains(party))
                        .forEach(party -> sendToPlayers(party.getMemberIds(),
                                                        new MatchmakerMessage.PotentialMatchInfo(queueInfo.name(),
                                                                                                 true)));
        previousPotentialMatches.stream()
                                .filter(party -> !potentialMatches.contains(party))
                                .forEach(party -> sendToPlayers(party.getMemberIds(),
                                                                new MatchmakerMessage.PotentialMatchInfo(
                                                                        queueInfo.name(), false)));
    }

    /// The parties outside the queue that the matchmaker would match with the waiting searches, each simulated on its
    /// own. The simulations are independent and the matchmakers keep no state, so they run in parallel; parties that
    /// can't fill a game with the waiting searches are skipped without one.
    CompletableFuture<Set<Party>> findPotentialMatches(List<Search> waitingSearches) {
        if (waitingSearches.isEmpty()) {
            return CompletableFuture.completedFuture(Set.of());
        }

        int teamSize = queueInfo.teamSize();
        int waitingPlayers = waitingSearches.stream().mapToInt(Search::size).sum();
        Set<Party> waitingParties = waitingSearches.stream().map(Search::party).collect(Collectors.toSet());
        Map<Party, CompletableFuture<Boolean>> simulations = new HashMap<>();
        partyMemberRegistry.getParties().stream().filter(party -> {
            int size = party.getSize();
            return size > 0
                   && size <= teamSize
                   && waitingPlayers + size >= 2 * teamSize
                   && !waitingParties.contains(party)
                   && !isLaunching(party);
        }).forEach(party -> simulations.put(party, CompletableFuture.supplyAsync(
                () -> wouldMatch(waitingSearches, party), potentialMatchExecutor)));

        return CompletableFuture.allOf(simulations.values().toArray(CompletableFuture[]::new))
                                .thenApply(_ -> simulations.entrySet()
                                                           .stream()
                                                           .filter(simulation -> simulation.getValue().join())
                                                           .map(Map.Entry::getKey)
                                                           .collect(Collectors.toSet()));
    }

    private boolean wouldMatch(List<Search> waitingSearches, Party party) {
        try {
            Search candidate = createSearch(party);
            List<Search> searches = new ArrayList<>(waitingSearches.size() + 1);
            searches.addAll(waitingSearches);
            searches.add(candidate);
            return matchmaker.find(searches, queueInfo.teamSize(), queueInfo.leaderboard().id())
                             .matches()
                             .stream()
                             .flatMap(Match::searches)
                             .anyMatch(search -> search == candidate);
        } catch (RuntimeException e) {
            LOG.warn("Unable to simulate a {} match for party with players {}", queueInfo.name(),
                     party.getMemberIds(), e);
            return false;
        }
    }

    /// Tells the players their match was found and launches its game, telling them if that fails.
    private void launch(Match match) {
        Set<Party> matchedParties = match.searches().map(Search::party).collect(Collectors.toSet());
        Set<Integer> playerIds = matchedParties.stream()
                                               .flatMap(party -> party.getMemberIds().stream())
                                               .collect(Collectors.toSet());
        launchingPlayerIds.addAll(playerIds);
        sendToPlayers(playerIds, new MatchmakerMessage.MatchmakerMatchFoundResponse(queueInfo.name()));
        matchFoundEvent.fire(new MatchFoundEvent(queueInfo.asQueue(), matchedParties));

        launchExecutor.execute(() -> {
            try (MDCInterceptor.MDCScope _ = queueMdcScope()) {
                switch (matchLauncher.launch(match, queueInfo)) {
                    case MatchLauncher.LaunchOutcome.Launched _ -> {}
                    case MatchLauncher.LaunchOutcome.Failed failed -> cancel(playerIds, failed.gameId());
                }
            } catch (RuntimeException e) {
                LOG.error("Unable to launch the game of players {}", playerIds, e);
                cancel(playerIds, null);
            } finally {
                launchingPlayerIds.removeAll(playerIds);
            }
        });
    }

    /// The launch request consumes the locks only if it reached the game service, so they are released in case it
    /// didn't.
    private void cancel(Set<Integer> playerIds, @Nullable Integer gameId) {
        playerLocker.release(playerIds);
        sendToPlayers(playerIds, new MatchmakerMessage.MatchmakerMatchCancelledResponse(gameId));
    }

    /// Whether a member of the party is in a match of this queue whose game is being launched.
    boolean isLaunching(Party party) {
        return party.getMemberIds().stream().anyMatch(this::isLaunching);
    }

    boolean isLaunching(int playerId) {
        return launchingPlayerIds.contains(playerId);
    }

    /// Whether the player is in a party searching in this queue.
    boolean isSearching(int playerId) {
        return searchingPlayerIds().contains(playerId);
    }

    /// The players of the parties searching in this queue.
    Set<Integer> searchingPlayerIds() {
        return parties.values()
                      .stream()
                      .flatMap(search -> search.playerRatings().keySet().stream())
                      .map(Party.Player::getId)
                      .collect(Collectors.toSet());
    }

    /// The parties searching in this queue with any of the players.
    Set<Party> partiesWith(Collection<Integer> playerIds) {
        return parties.values()
                      .stream()
                      .filter(search -> search.playerRatings()
                                              .keySet()
                                              .stream()
                                              .anyMatch(player -> playerIds.contains(player.getId())))
                      .map(Search::party)
                      .collect(Collectors.toSet());
    }

    private void sendToPlayers(Set<Integer> playerIds, MatchmakerMessage.Server message) {
        playerIds.forEach(playerId -> matchmakerEmitter.send(OutboundLobbyMessage.forPlayer(playerId, message)));
    }

    void addParty(Party party) {
        withLock(() -> {
            parties.computeIfAbsent(party, this::createSearch);
            sendUpdate();
        });
        MatchmakerMessage.SearchInfo searchInfo = new MatchmakerMessage.SearchInfo(queueInfo.name(),
                                                                                   MatchmakerState.START);
        party.getMemberIds()
             .forEach(playerId -> matchmakerEmitter.send(OutboundLobbyMessage.forPlayer(playerId, searchInfo)));
    }

    void removeParty(Party party) {
        boolean removed = withLock(() -> {
            if (parties.remove(party) == null) {
                return false;
            }
            sendUpdate();
            return true;
        });
        // Parties are removed from every queue when they change, most of which they aren't searching in
        if (!removed) {
            return;
        }
        MatchmakerMessage.SearchInfo searchInfo = new MatchmakerMessage.SearchInfo(queueInfo.name(),
                                                                                   MatchmakerState.STOP);
        party.getMemberIds()
             .forEach(playerId -> matchmakerEmitter.send(OutboundLobbyMessage.forPlayer(playerId, searchInfo)));
    }

    private Search createSearch(Party party) {
        Map<Party.Player, SearchRating> playerRatings = party.getPlayers()
                                                             .stream()
                                                             .collect(Collectors.toMap(Function.identity(),
                                                                                       this::searchRating));
        return new Search(party, playerRatings, 0);
    }

    private SearchRating searchRating(Party.Player player) {
        List<Leaderboard> initializerChain = new ArrayList<>();
        for (Leaderboard current = queueInfo.leaderboard(); current != null; current = current.initializer()) {
            initializerChain.add(current);
        }
        Leaderboard leaderboard = initializerChain.getFirst();
        for (Leaderboard source : initializerChain) {
            LeaderboardRating rating = player.getRating(source.id());
            if (rating == null) {
                continue;
            }
            if (rating.leaderboardId() == leaderboard.id()) {
                return new SearchRating(rating.totalGames(), rating.mean(), rating.deviation());
            }
            LOG.debug("Player {} has no {} rating, starting from their {} rating", player.getId(),
                      leaderboard.technicalName(), source.technicalName());
            return initializedFrom(rating);
        }
        LOG.debug("Player {} has no {} rating, starting from the initial rating", player.getId(),
                  leaderboard.technicalName());
        return new SearchRating(0, 1500, 500);
    }

    private static SearchRating initializedFrom(LeaderboardRating rating) {
        if (rating.deviation() > MAX_INITIALIZED_DEVIATION) {
            return new SearchRating(rating.totalGames(), rating.mean(), rating.deviation());
        }
        return new SearchRating(rating.totalGames(), rating.mean(),
                                Math.min(rating.deviation() + INITIALIZER_DEVIATION_INCREASE,
                                         MAX_INITIALIZED_DEVIATION));
    }

    boolean matches(QueueInfo queueInfo) {
        return Objects.equals(this.queueInfo, queueInfo);
    }

    void sendUpdate() {
        queueUpdateEvent.fire(new QueueUpdateEvent(queueInfo.asQueue(), asMessage()));
    }

    MatchmakerQueueInfo asMessage() {
        return new MatchmakerQueueInfo(queueInfo.name(), popTime.atOffset(ZoneOffset.UTC),
                                       Duration.between(instantSource.instant(), popTime), queueInfo.teamSize(),
                                       parties.keySet().stream().mapToInt(Party::getSize).sum());
    }

    private void withLock(Runnable action) {
        withLock(() -> {
            action.run();
            return null;
        });
    }

    private <T extends @Nullable Object> T withLock(Supplier<T> supplier) {
        queueLock.lock();
        try (MDCInterceptor.MDCScope _ = queueMdcScope()) {
            return supplier.get();
        } finally {
            queueLock.unlock();
        }
    }

    private MDCInterceptor.MDCScope queueMdcScope() {
        return MDCInterceptor.MDCScope.of(MDCInterceptor.QUEUE_ID, queueInfo.name());
    }

}
