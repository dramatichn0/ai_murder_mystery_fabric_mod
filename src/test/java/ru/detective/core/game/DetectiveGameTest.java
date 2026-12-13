package ru.detective.core.game;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DetectiveGameTest {
    private static final UUID FIRST = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SECOND = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID STRANGER = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final List<String> NPCS = List.of("npc-1", "npc-2", "npc-3", "npc-4",
            "npc-5", "npc-6", "npc-7", "npc-8");
    private static final String KILLER = "npc-8";
    private final FakeClock clock = new FakeClock();
    private DetectiveGame game = new DetectiveGame(GameRules.DEFAULT, clock::now);

    @Test
    void defaultsAndInitialState() {
        assertEquals(60, GameRules.DEFAULT.investigationSeconds());
        assertEquals(60, GameRules.DEFAULT.huntSeconds());
        assertEquals(1, GameRules.DEFAULT.mistakesAllowed());
        assertEquals(1, GameRules.DEFAULT.huntBudget());
        assertEquals(3, GameRules.DEFAULT.killerWinThreshold());
        assertEquals(8, GameRules.DEFAULT.npcCount());
        assertEquals(GamePhase.LOBBY, game.snapshot().phase());
        assertEquals(GameOutcome.NONE, game.snapshot().outcome());
        start();
        assertEquals(GamePhase.LOADING, game.snapshot().phase());
        assertEquals(9, game.snapshot().innocentCount());
        assertEquals(8, game.snapshot().aliveNpcCount());
        assertEquals(2, game.snapshot().liveInvestigators().size());
        assertEquals(KILLER, game.adminKillerNpcId());
    }

    @Test
    void readinessGatesInvestigationAndItsClock() {
        start();
        long epoch = game.epoch();
        clock.advance(10_000);
        game.tick();
        assertEquals(GamePhase.LOADING, game.snapshot().phase());
        assertEquals(epoch, game.epoch());
        game.ready();
        assertEquals(1, game.snapshot().round());
        assertEquals(0, game.snapshot().phaseElapsedSeconds());
        assertTrue(game.epoch() > epoch);
        assertThrows(IllegalStateException.class, game::ready);
        clock.advance(GameRules.DEFAULT.investigationSeconds() - 1L);
        game.tick();
        assertEquals(GamePhase.INVESTIGATION, game.snapshot().phase());
        clock.advance(1);
        game.tick();
        assertEquals(GamePhase.MEETING, game.snapshot().phase());
        clock.advance(20);
        game.tick();
        assertEquals(GamePhase.ACCUSATION, game.snapshot().phase());
    }

    @Test
    void timersAccusationTimeoutHuntWithoutNearbyVictimAndRoundIncrement() {
        startReady();
        clock.advance(GameRules.DEFAULT.investigationSeconds());
        game.tick();
        assertEquals(GamePhase.MEETING, game.snapshot().phase());
        clock.advance(20);
        game.tick();
        assertEquals(GamePhase.ACCUSATION, game.snapshot().phase());
        clock.advance(GameRules.DEFAULT.accusationTimeoutSeconds() - 1);
        game.tick();
        assertEquals(GamePhase.ACCUSATION, game.snapshot().phase());
        clock.advance(1);
        game.tick();
        skipNoDecisionIfNeeded();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        clock.advance(GameRules.DEFAULT.huntSeconds() - 1);
        game.tick();
        assertEquals(9, game.snapshot().innocentCount());
        clock.advance(1);
        game.tick();
        assertEquals(GamePhase.INVESTIGATION, game.snapshot().phase());
        assertEquals(2, game.snapshot().round());
        assertEquals(9, game.snapshot().innocentCount());
        assertTrue(game.snapshot().aliveNpcIds().contains("npc-1"));
        assertEquals(0, eventsOfType("NPC_KILLED"));
    }

    @Test
    void investigationIsTripledAfterFirstHunt() {
        startReady();
        assertEquals(60, game.investigationLimitSeconds());
        enterHunt();
        game.skipPhase(); // HUNT -> INVESTIGATION (round 2)
        assertEquals(2, game.snapshot().round());
        assertEquals(60 * DetectiveGame.POST_HUNT_INVESTIGATION_MULTIPLIER, game.investigationLimitSeconds());
    }

    @Test
    void noDecisionWaitsTwentySecondsBeforeHunt() {
        startReady();
        game.skipPhase();
        game.skipPhase();
        game.abstain(FIRST);
        game.abstain(SECOND);
        assertEquals(GamePhase.NO_DECISION, game.snapshot().phase());
        clock.advance(19);
        game.tick();
        assertEquals(GamePhase.NO_DECISION, game.snapshot().phase());
        clock.advance(1);
        game.tick();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
    }

    @Test
    void revengeHuntHasNoTimerAndOnlyEndsByKnifeOrCapture() {
        game = new DetectiveGame(new GameRules(360, 90, 30, 1, 2), clock::now);
        startReady();
        game.skipPhase();
        game.skipPhase();
        game.vote(FIRST, KILLER);
        game.vote(SECOND, KILLER);
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertTrue(game.snapshot().huntTimed() == false);
        clock.advance(190);
        game.tick();
        assertEquals(GamePhase.HUNT, game.snapshot().phase(), "чейз не должен заканчиваться по таймеру");
        game.captureInvestigator(FIRST);
        game.captureInvestigator(SECOND);
        assertEquals(GamePhase.RESULTS, game.snapshot().phase());
        assertEquals(GameOutcome.SECRET_DOOMED, game.snapshot().outcome());
    }

    @Test
    void lateTickAdvancesOnlyOnePhase() {
        startReady();
        clock.advance(100_000);
        game.tick();
        assertEquals(GamePhase.MEETING, game.snapshot().phase());
        game.tick();
        assertEquals(GamePhase.MEETING, game.snapshot().phase());
    }

    @Test
    void monotonicClockCanWrapLikeSystemNanoTime() {
        clock.nanos = Long.MAX_VALUE - 5_000_000_000L;
        startReady();
        clock.advance(360);
        game.tick();
        assertEquals(GamePhase.MEETING, game.snapshot().phase());
    }

    @Test
    void earlyAccusationRequiresBothLivingPlayers() {
        startReady();
        game.requestAccusation(FIRST);
        game.requestAccusation(FIRST);
        assertEquals(GamePhase.INVESTIGATION, game.snapshot().phase());
        assertThrows(IllegalArgumentException.class, () -> game.requestAccusation(STRANGER));
        game.requestAccusation(SECOND);
        assertEquals(GamePhase.ACCUSATION, game.snapshot().phase());
    }

    @Test
    void oneRemainingPlayerCanRequestAndVoteAlone() {
        startReady();
        enterHunt();
        game.captureInvestigator(SECOND);
        game.skipPhase();
        game.requestAccusation(FIRST);
        assertEquals(GamePhase.ACCUSATION, game.snapshot().phase());
        game.vote(FIRST, KILLER);
        skipNoDecisionIfNeeded();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertEquals(GameOutcome.NONE, game.snapshot().outcome());
        hitKillerFourTimes();
        assertEquals(GameOutcome.INNOCENTS_WIN, game.snapshot().outcome());
    }

    @Test
    void firstWrongfulExileToleratedSecondEndsGame() {
        startReady();
        exile("npc-1");
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertEquals(1, game.snapshot().wrongfulExiles());
        assertEquals(8, game.snapshot().innocentCount());
        game.skipPhase();
        exile("npc-3");
        assertEquals(GamePhase.RESULTS, game.snapshot().phase());
        assertEquals(GameOutcome.KILLER_WIN, game.snapshot().outcome());
        assertEquals(2, game.snapshot().wrongfulExiles());
        assertEquals(2, eventsOfType("NPC_EXILED"));
    }

    @Test
    void wrongfulExileEntersPunishmentPhaseBeforeHunt() {
        startReady();
        game.skipPhase(); // INVESTIGATION -> MEETING
        game.skipPhase(); // MEETING -> ACCUSATION
        game.vote(FIRST, "npc-1");
        game.vote(SECOND, "npc-1");
        assertEquals(GamePhase.PUNISHMENT, game.snapshot().phase());
        assertEquals(1, game.snapshot().wrongfulExiles());
        // Таймер фазы наказания не переводит в охоту раньше времени.
        clock.advance(GameRules.DEFAULT.punishmentSeconds() - 1);
        game.tick();
        assertEquals(GamePhase.PUNISHMENT, game.snapshot().phase());
        clock.advance(1);
        game.tick();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertEquals(1, game.snapshot().wrongfulExiles());
    }

    @Test
    void killerExileWinsAfterFirstMistakeAtExactThresholdBoundary() {
        game = new DetectiveGame(new GameRules(360, 90, 30, 1, 1, 6, 8), clock::now);
        startReady();
        exile("npc-1"); // Eight innocents remain; no automatic NPC death without a nearby target.
        game.skipPhase();
        assertEquals(8, game.snapshot().innocentCount());
        exile(KILLER);
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        hitKillerFourTimes();
        assertEquals(GameOutcome.INNOCENTS_WIN, game.snapshot().outcome());
        assertEquals(1, game.snapshot().wrongfulExiles());
        assertEquals(8, game.snapshot().innocentCount());
        assertEquals(0, eventsOfType("NPC_KILLED"));
    }

    @Test
    void unanimousAbstainSkipsExile() {
        startReady();
        game.skipPhase();
        game.skipPhase(); // MEETING -> ACCUSATION
        game.abstain(FIRST);
        assertEquals(GamePhase.ACCUSATION, game.snapshot().phase());
        game.abstain(SECOND);
        skipNoDecisionIfNeeded();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertEquals(9, game.snapshot().innocentCount());
        assertEquals(0, game.snapshot().wrongfulExiles());
    }

    @Test
    void disagreementAndMissingVotesDoNotExileOnTimeout() {
        startReady();
        game.skipPhase();
        game.skipPhase(); // MEETING -> ACCUSATION
        game.vote(FIRST, "npc-1");
        game.vote(SECOND, "npc-2");
        clock.advance(GameRules.DEFAULT.accusationTimeoutSeconds());
        game.tick();
        skipNoDecisionIfNeeded();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertEquals(9, game.snapshot().innocentCount());
        assertTrue(game.snapshot().votes().isEmpty());
        game.skipPhase();
        game.skipPhase();
        game.skipPhase(); // INVESTIGATION -> MEETING -> ACCUSATION
        game.vote(FIRST, KILLER);
        clock.advance(GameRules.DEFAULT.accusationTimeoutSeconds());
        game.tick();
        skipNoDecisionIfNeeded();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertEquals(GameOutcome.NONE, game.snapshot().outcome());
        assertEquals(0, eventsOfType("NPC_EXILED"));
    }

    @Test
    void votesCanBeRevisedBeforeConsensus() {
        startReady();
        game.skipPhase();
        game.skipPhase(); // MEETING -> ACCUSATION
        game.vote(FIRST, "npc-1");
        game.vote(SECOND, KILLER);
        game.vote(FIRST, KILLER);
        skipNoDecisionIfNeeded();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertEquals(GameOutcome.NONE, game.snapshot().outcome());
        hitKillerFourTimes();
        assertEquals(GameOutcome.INNOCENTS_WIN, game.snapshot().outcome());
    }

    @Test
    void killerAccusationStartsHuntAndFourKnifeHitsWin() {
        assertFalse(game.hitKiller());
        assertEquals(0, game.killerHits());
        startReady();
        assertFalse(game.hitKiller());
        assertEquals(GamePhase.INVESTIGATION, game.snapshot().phase());
        game.skipPhase(); // INVESTIGATION -> MEETING
        game.skipPhase(); // MEETING -> ACCUSATION
        game.vote(FIRST, KILLER);
        assertEquals(GamePhase.ACCUSATION, game.snapshot().phase());
        assertEquals(0, eventsOfType("KILLER_REVEALED"));
        game.vote(SECOND, KILLER);
        skipNoDecisionIfNeeded();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertEquals(GameOutcome.NONE, game.snapshot().outcome());
        assertEquals(0, game.killerHits());
        assertEquals(1, eventsOfType("KILLER_REVEALED"));
        assertFalse(game.isNpcAlive(KILLER));
        for (int hit = 1; hit <= 4; hit++) {
            assertTrue(game.hitKiller());
            assertEquals(hit, game.killerHits());
            if (hit < 4) assertEquals(GamePhase.HUNT, game.snapshot().phase());
        }
        assertEquals(GamePhase.RESULTS, game.snapshot().phase());
        assertEquals(GameOutcome.INNOCENTS_WIN, game.snapshot().outcome());
        assertFalse(game.hitKiller());
        assertEquals(4, game.killerHits());
    }

    @Test
    void killerHitsResetOnNewHuntAndStop() {
        startReady();
        enterHunt();
        assertTrue(game.hitKiller());
        assertEquals(1, game.killerHits());
        assertEquals(1, game.journal().stream().filter(event -> event.type().equals("KILLER_HIT")).count());
        game.skipPhase(); // HUNT -> INVESTIGATION
        assertEquals(0, game.killerHits());
        enterHunt();
        assertTrue(game.hitKiller());
        assertEquals(1, game.killerHits());
        game.stop();
        assertEquals(0, game.killerHits());
        assertFalse(game.hitKiller());
        assertEquals(0, game.killerHits());
    }

    @Test
    void invalidVotesAndDeadVotersLeaveStateAndJournalUntouched() {
        startReady();
        enterHunt();
        game.captureInvestigator(SECOND);
        game.skipPhase();
        game.skipPhase(); // MEETING
        game.skipPhase();
        game.vote(FIRST, "npc-1"); // One remaining player exiles immediately.
        game.skipPhase(); // PUNISHMENT -> HUNT; no world-selected victim means no NPC death.
        game.skipPhase(); // HUNT -> INVESTIGATION
        game.skipPhase(); // INVESTIGATION -> MEETING
        game.skipPhase(); // MEETING -> ACCUSATION
        GameSnapshot before = game.snapshot();
        List<GameEvent> journal = game.journal();
        assertThrows(IllegalArgumentException.class, () -> game.vote(FIRST, "npc-1"));
        assertThrows(IllegalArgumentException.class, () -> game.vote(FIRST, "missing"));
        assertThrows(IllegalArgumentException.class, () -> game.vote(SECOND, KILLER));
        assertThrows(IllegalArgumentException.class, () -> game.vote(STRANGER, KILLER));
        assertThrows(NullPointerException.class, () -> game.vote(FIRST, null));
        assertEquals(before, game.snapshot());
        assertEquals(journal, game.journal());
    }

    @Test
    void huntCaptureConsumesBudgetAndPreventsAdditionalNpcKill() {
        startReady();
        enterHunt();
        game.captureInvestigator(FIRST);
        assertEquals(1, game.snapshot().huntBudgetUsed());
        assertEquals(8, game.snapshot().innocentCount());
        GameSnapshot before = game.snapshot();
        assertThrows(IllegalArgumentException.class, () -> game.captureInvestigator(FIRST));
        assertThrows(IllegalStateException.class, () -> game.captureInvestigator(SECOND));
        assertEquals(before, game.snapshot());
        game.skipPhase();
        assertEquals(8, game.snapshot().aliveNpcCount());
        assertEquals(8, game.snapshot().innocentCount());
        assertEquals(0, eventsOfType("NPC_KILLED"));
        assertEquals(0, game.snapshot().huntBudgetUsed());
    }

    @Test
    void huntBudgetResetsOnlyOnNewHuntAndNoDuplicateCapture() {
        startReady();
        enterHunt();
        game.captureInvestigator(FIRST);
        assertThrows(IllegalStateException.class, () -> game.forcePhase(GamePhase.HUNT));
        assertEquals(1, game.snapshot().huntBudgetUsed());
        game.skipPhase();
        enterHunt();
        assertThrows(IllegalArgumentException.class, () -> game.captureInvestigator(FIRST));
        game.captureInvestigator(SECOND);
        assertEquals(GameOutcome.KILLER_WIN, game.snapshot().outcome());
        assertEquals(2, eventsOfType("INVESTIGATOR_CAPTURED"));
        assertEquals(0, eventsOfType("NPC_KILLED"));
    }

    @Test
    void bothPlayersCapturedLosesEvenWithManyInnocentsRemaining() {
        game = new DetectiveGame(new GameRules(360, 90, 30, 1, 2), clock::now);
        startReady();
        enterHunt();
        game.captureInvestigator(FIRST);
        game.captureInvestigator(SECOND);
        assertEquals(7, game.snapshot().innocentCount());
        assertEquals(GamePhase.RESULTS, game.snapshot().phase());
        assertEquals(GameOutcome.KILLER_WIN, game.snapshot().outcome());
        assertEquals(2, game.snapshot().huntBudgetUsed());
        assertThrows(IllegalStateException.class, () -> game.captureInvestigator(FIRST));
    }

    @Test
    void remainingBudgetAfterOneCaptureDoesNotCauseNpcDeathWithoutWorldTarget() {
        game = new DetectiveGame(new GameRules(360, 90, 30, 1, 2), clock::now);
        startReady();
        enterHunt();
        game.captureInvestigator(FIRST);
        game.skipPhase();
        assertEquals(8, game.snapshot().aliveNpcCount());
        assertEquals(0, eventsOfType("NPC_KILLED"));
    }

    @Test
    void zeroHuntBudgetDisablesAllHuntEliminations() {
        game = new DetectiveGame(new GameRules(360, 90, 30, 1, 0), clock::now);
        startReady();
        enterHunt();
        assertThrows(IllegalStateException.class, () -> game.captureInvestigator(FIRST));
        game.skipPhase();
        assertEquals(9, game.snapshot().innocentCount());
        assertEquals(0, eventsOfType("NPC_KILLED"));
    }

    @Test
    void noWorldSelectedVictimsDoNotTriggerKillerThreshold() {
        startReady();
        for (int hunt = 0; hunt < 6; hunt++) {
            enterHunt();
            game.skipPhase();
        }
        assertEquals(9, game.snapshot().innocentCount());
        assertEquals(GameOutcome.NONE, game.snapshot().outcome());
        assertEquals(GamePhase.INVESTIGATION, game.snapshot().phase());
        assertEquals(0, eventsOfType("NPC_KILLED"));
    }

    @Test
    void configurableThresholdAndNpcCountApply() {
        game = new DetectiveGame(new GameRules(3, 4, 5, 1, 1, 2, 2), clock::now);
        game.start(List.of(FIRST, SECOND), List.of("innocent", "killer"), "killer");
        game.ready();
        assertEquals(3, game.snapshot().innocentCount());
        clock.advance(3);
        game.tick();
        assertEquals(GamePhase.MEETING, game.snapshot().phase());
        clock.advance(20);
        game.tick();
        assertEquals(GamePhase.ACCUSATION, game.snapshot().phase());
        clock.advance(5);
        game.tick();
        skipNoDecisionIfNeeded();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        clock.advance(4);
        game.tick();
        assertEquals(3, game.snapshot().innocentCount());
        assertEquals(GameOutcome.NONE, game.snapshot().outcome());
    }

    @Test
    void zeroMistakesAllowedLosesOnFirstWrongfulExile() {
        game = new DetectiveGame(new GameRules(360, 90, 30, 0, 1), clock::now);
        startReady();
        exile("npc-1");
        assertEquals(GameOutcome.KILLER_WIN, game.snapshot().outcome());
    }

    @Test
    void endOfHuntDoesNotKillWithoutServerSelectedNearbyVictim() {
        startReady();
        enterHunt();
        game.skipPhase();
        assertTrue(game.snapshot().aliveNpcIds().contains("npc-1"));
        assertTrue(game.snapshot().aliveNpcIds().contains(KILLER));
        enterHunt();
        game.skipPhase();
        assertTrue(game.snapshot().aliveNpcIds().contains("npc-2"));
        assertEquals(0, eventsOfType("NPC_KILLED"));
    }

    @Test
    void zeroWinThresholdDoesNotCauseNpcDeathWithoutWorldTarget() {
        game = new DetectiveGame(new GameRules(360, 90, 30, 1, 1, 0, 2), clock::now);
        game.start(List.of(FIRST, SECOND), List.of("npc-1", KILLER), KILLER);
        game.ready();
        enterHunt();
        game.skipPhase();
        assertEquals(2, game.snapshot().aliveNpcCount());
        enterHunt();
        game.skipPhase();
        assertEquals(2, game.snapshot().aliveNpcCount());
        assertEquals(0, eventsOfType("NPC_KILLED"));
        assertEquals(GamePhase.INVESTIGATION, game.snapshot().phase());
    }

    @Test
    void serverSelectedNearbyNpcIsKilledAndConsumesHuntBudget() {
        startReady();
        enterHunt();
        assertTrue(game.killNpcDuringHunt("npc-1"));
        assertFalse(game.snapshot().aliveNpcIds().contains("npc-1"));
        assertEquals(1, game.snapshot().huntBudgetUsed());
        assertEquals(1, eventsOfType("NPC_KILLED"));
        game.skipPhase();
        assertEquals(7, game.snapshot().aliveNpcCount());
        assertEquals(1, eventsOfType("NPC_KILLED"));
    }

    @Test
    void temporaryCorpseSpawnStateKeepsKilledNpcIdentityOutOfLivingRoster() {
        startReady();
        enterHunt();
        String corpseProfileId = "npc-1";
        assertTrue(game.snapshot().aliveNpcIds().contains(corpseProfileId));
        assertTrue(game.killNpcDuringHunt(corpseProfileId));
        // Temporary contract: the world retains this profile/entity as a corpse,
        // while the living roster no longer treats it as an attackable NPC.
        assertFalse(game.snapshot().aliveNpcIds().contains(corpseProfileId));
        assertTrue(game.journal().stream().anyMatch(event -> event.type().equals("NPC_KILLED")
                && event.subject().equals(corpseProfileId)));
        assertFalse(game.killNpcDuringHunt(corpseProfileId));
    }

    @Test
    void temporaryTwoNpcHuntCanSelectSecondNpcAsKillerPrey() {
        startReady();
        enterHunt();
        String killer = game.adminKillerNpcId();
        String secondNpc = NPCS.stream().filter(id -> !id.equals(killer)).skip(1).findFirst().orElseThrow();
        assertTrue(game.snapshot().aliveNpcIds().contains(secondNpc));
        assertTrue(game.killNpcDuringHunt(secondNpc));
        assertEquals(1, eventsOfType("NPC_KILLED"));
        assertFalse(game.snapshot().aliveNpcIds().contains(secondNpc));
        assertTrue(game.snapshot().aliveNpcIds().contains(killer));
    }

    @Test
    void serverSelectedNpcKillRejectsKillerDeadVictimAndExhaustedBudget() {
        startReady();
        enterHunt();
        assertFalse(game.killNpcDuringHunt(KILLER));
        assertTrue(game.killNpcDuringHunt("npc-1"));
        assertFalse(game.killNpcDuringHunt("npc-2"));
        assertFalse(game.killNpcDuringHunt("npc-1"));
        assertThrows(NullPointerException.class, () -> game.killNpcDuringHunt(null));
    }

    @Test
    void invalidStartIsAtomicAndRequiresTwoDistinctPlayersFullRosterAndKiller() {
        GameSnapshot before = game.snapshot();
        assertThrows(IllegalArgumentException.class, () -> game.start(List.of(FIRST), NPCS, KILLER));
        assertThrows(IllegalArgumentException.class,
                () -> game.start(List.of(FIRST, FIRST), NPCS, KILLER));
        assertThrows(IllegalArgumentException.class,
                () -> game.start(List.of(FIRST, SECOND, STRANGER), NPCS, KILLER));
        assertThrows(IllegalArgumentException.class,
                () -> game.start(List.of(FIRST, SECOND), NPCS.subList(0, 7), KILLER));
        List<String> duplicateRoster = new ArrayList<>(NPCS);
        duplicateRoster.set(0, KILLER);
        assertThrows(IllegalArgumentException.class,
                () -> game.start(List.of(FIRST, SECOND), duplicateRoster, KILLER));
        List<String> blankRoster = new ArrayList<>(NPCS);
        blankRoster.set(0, " ");
        assertThrows(IllegalArgumentException.class,
                () -> game.start(List.of(FIRST, SECOND), blankRoster, KILLER));
        assertThrows(IllegalArgumentException.class,
                () -> game.start(List.of(FIRST, SECOND), NPCS, "missing"));
        assertEquals(before, game.snapshot());
        assertTrue(game.journal().isEmpty());
    }

    @Test
    void invalidTransitionsDoNotMutateState() {
        assertThrows(IllegalStateException.class, game::ready);
        assertThrows(IllegalStateException.class, game::skipPhase);
        assertThrows(IllegalStateException.class, () -> game.vote(FIRST, KILLER));
        assertThrows(IllegalStateException.class, () -> game.captureInvestigator(FIRST));
        start();
        GameSnapshot before = game.snapshot();
        List<GameEvent> journal = game.journal();
        assertThrows(IllegalStateException.class, this::start);
        assertThrows(IllegalStateException.class, () -> game.forcePhase(GamePhase.HUNT));
        assertThrows(IllegalStateException.class, () -> game.forcePhase(GamePhase.RESULTS));
        assertThrows(IllegalStateException.class, () -> game.requestAccusation(FIRST));
        assertEquals(before, game.snapshot());
        assertEquals(journal, game.journal());
    }

    @Test
    void forcedPhasesUseNormalBoundariesAndNeverReviveOrExileTwice() {
        start();
        game.forcePhase(GamePhase.INVESTIGATION);
        game.forcePhase(GamePhase.ACCUSATION);
        game.skipPhase(); // ACCUSATION is reached through MEETING
        game.vote(FIRST, "npc-1");
        game.forcePhase(GamePhase.NO_DECISION); // Incomplete consensus does not exile.
        game.forcePhase(GamePhase.HUNT);
        assertEquals(9, game.snapshot().innocentCount());
        game.captureInvestigator(FIRST);
        assertThrows(IllegalStateException.class, () -> game.forcePhase(GamePhase.ACCUSATION));
        game.forcePhase(GamePhase.INVESTIGATION);
        assertEquals(1, game.snapshot().liveInvestigators().size());
        game.forcePhase(GamePhase.ACCUSATION);
        game.skipPhase(); // ACCUSATION is reached through MEETING
        game.vote(SECOND, "npc-1");
        assertEquals(GamePhase.PUNISHMENT, game.snapshot().phase());
        game.skipPhase(); // PUNISHMENT -> HUNT
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        assertThrows(IllegalStateException.class, () -> game.forcePhase(GamePhase.HUNT));
        assertEquals(1, eventsOfType("NPC_EXILED"));
    }

    @Test
    void resultsAreTerminalUntilStopAndRetainImmutableState() {
        startReady();
        exile(KILLER);
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        hitKillerFourTimes();
        GameSnapshot before = game.snapshot();
        List<GameEvent> journal = game.journal();
        clock.advance(10_000);
        game.tick();
        assertEquals(before, game.snapshot());
        assertEquals(journal, game.journal());
        assertThrows(IllegalStateException.class, game::skipPhase);
        assertThrows(IllegalStateException.class, game::ready);
        assertThrows(IllegalStateException.class, this::start);
    }

    @Test
    void stopResetsAllStateAndInvalidatesAsyncEpoch() {
        startReady();
        exile("npc-1");
        game.captureInvestigator(FIRST);
        long epoch = game.epoch();
        GameSnapshot old = game.snapshot();
        List<GameEvent> oldJournal = game.journal();
        game.stop();
        GameSnapshot reset = game.snapshot();
        assertTrue(reset.epoch() > epoch);
        assertEquals(GamePhase.LOBBY, reset.phase());
        assertEquals(GameOutcome.NONE, reset.outcome());
        assertEquals(0, reset.round());
        assertEquals(0, reset.innocentCount());
        assertEquals(0, reset.wrongfulExiles());
        assertEquals(0, reset.huntBudgetUsed());
        assertTrue(reset.liveInvestigators().isEmpty());
        assertTrue(reset.aliveNpcIds().isEmpty());
        assertTrue(reset.votes().isEmpty());
        assertNull(game.adminKillerNpcId());
        assertEquals(1, game.journal().size());
        assertEquals("LOBBY", game.journal().getFirst().subject());
        assertEquals(7, old.innocentCount());
        assertTrue(oldJournal.size() > game.journal().size());
        startReady();
        assertEquals(1, game.snapshot().round());
        assertEquals(9, game.snapshot().innocentCount());
        assertTrue(game.snapshot().liveInvestigators().contains(FIRST));
        assertTrue(game.snapshot().aliveNpcIds().contains("npc-1"));
    }

    @Test
    void snapshotsAndJournalAreDeeplyImmutableAndDoNotExposeKillerRole() {
        startReady();
        GameSnapshot old = game.snapshot();
        List<GameEvent> oldJournal = game.journal();
        assertThrows(UnsupportedOperationException.class, () -> old.liveInvestigators().clear());
        assertThrows(UnsupportedOperationException.class, () -> old.aliveNpcIds().clear());
        assertThrows(UnsupportedOperationException.class, () -> old.votes().put(FIRST, KILLER));
        assertThrows(UnsupportedOperationException.class, oldJournal::clear);
        for (var component : GameSnapshot.class.getRecordComponents()) {
            assertFalse(component.getName().toLowerCase().contains("killer"));
        }
        assertTrue(oldJournal.stream().noneMatch(event -> event.subject().equals(KILLER)
                || event.detail().equals(KILLER)));
        enterHunt();
        game.skipPhase();
        assertEquals(9, old.innocentCount());
        assertEquals(8, old.aliveNpcIds().size());
        assertTrue(game.journal().size() > oldJournal.size());
    }

    @Test
    void epochChangesAtEveryPhaseBoundaryIncludingStopButNotVotesOrTicks() {
        startReady();
        long first = game.epoch();
        game.tick();
        game.requestAccusation(FIRST);
        assertEquals(first, game.epoch());
        game.requestAccusation(SECOND);
        assertEquals(first + 1, game.epoch());
        game.vote(FIRST, KILLER);
        assertEquals(first + 1, game.epoch());
        game.vote(SECOND, KILLER);
        assertEquals(first + 2, game.epoch());
        game.stop();
        assertEquals(first + 3, game.epoch());
    }

    @Test
    void methodsRejectOtherThreadsBeforeMutation() throws InterruptedException {
        startReady();
        GameSnapshot before = game.snapshot();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                game.skipPhase();
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        });
        thread.start();
        thread.join();
        assertInstanceOf(IllegalStateException.class, failure.get());
        assertEquals(before, game.snapshot());
    }

    @Test
    void gameRulesRejectInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new GameRules(0, 90, 30, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new GameRules(360, 0, 30, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new GameRules(360, 90, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new GameRules(360, 90, 30, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new GameRules(360, 90, 30, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> new GameRules(360, 90, 30, 1, 10));
        assertThrows(IllegalArgumentException.class, () -> new GameRules(360, 90, 30, 1, 1, -1, 8));
        assertThrows(IllegalArgumentException.class, () -> new GameRules(360, 90, 30, 1, 1, 3, 1));
        // 8-аргументный конструктор: нулевая фаза наказания должна отклоняться так же,
        // как и остальные нулевые длительности (иначе phases зацикливаются на тике).
        assertThrows(IllegalArgumentException.class,
                () -> new GameRules(360, 90, 30, 0, 1, 1, 3, 8));
    }

    private void start() {
        game.start(List.of(FIRST, SECOND), NPCS, KILLER);
    }

    private void startReady() {
        start();
        game.ready();
    }

    private void enterHunt() {
        assertEquals(GamePhase.INVESTIGATION, game.snapshot().phase());
        game.skipPhase(); // INVESTIGATION -> MEETING
        game.skipPhase(); // MEETING -> ACCUSATION
        for (UUID investigator : List.of(FIRST, SECOND)) {
            if (game.snapshot().liveInvestigators().contains(investigator)) game.abstain(investigator);
        }
        if (game.snapshot().phase() == GamePhase.NO_DECISION) game.skipPhase();
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
    }

    private void exile(String npcId) {
        assertEquals(GamePhase.INVESTIGATION, game.snapshot().phase());
        game.skipPhase(); // INVESTIGATION -> MEETING
        game.skipPhase(); // MEETING -> ACCUSATION
        game.vote(FIRST, npcId);
        if (game.snapshot().phase() == GamePhase.ACCUSATION
                && game.snapshot().liveInvestigators().contains(SECOND)) game.vote(SECOND, npcId);
        // Невиновное изгнание проходит через фазу наказания; изгнание убийцы — сразу в охоту.
        if (game.snapshot().phase() == GamePhase.PUNISHMENT) game.skipPhase();
        if (game.snapshot().phase() == GamePhase.NO_DECISION) game.skipPhase();
    }

    /** После голосования без изгнания игра даёт 20 с на фразу «не определились». */
    private void skipNoDecisionIfNeeded() {
        if (game.snapshot().phase() == GamePhase.NO_DECISION) game.skipPhase();
    }

    private void hitKillerFourTimes() {
        assertEquals(GamePhase.HUNT, game.snapshot().phase());
        for (int hit = 0; hit < DetectiveGame.KILLER_HITS_TO_WIN; hit++) {
            assertTrue(game.hitKiller());
        }
        assertEquals(GameOutcome.INNOCENTS_WIN, game.snapshot().outcome());
    }

    private long eventsOfType(String type) {
        return game.journal().stream().filter(event -> event.type().equals(type)).count();
    }

    private static final class FakeClock {
        private long nanos;

        private long now() {
            return nanos;
        }

        private void advance(long seconds) {
            nanos += seconds * 1_000_000_000L;
        }
    }
}
