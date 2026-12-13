package ru.detective.core.game;

import java.util.UUID;

/** Неизменяемое публичное состояние; личность убийцы намеренно отсутствует. */
public record GameSnapshot(
        long epoch,
        long round,
        GamePhase phase,
        GameOutcome outcome,
        long phaseElapsedSeconds,
        int innocentCount,
        int aliveNpcCount,
        int wrongfulExiles,
        int huntBudgetUsed,
        int huntBudget,
        java.util.Set<UUID> liveInvestigators,
        java.util.Set<String> aliveNpcIds,
        java.util.Map<UUID, String> votes,
        int playerKills,
        int mistakes,
        boolean huntTimed) {
    public GameSnapshot {
        liveInvestigators = java.util.Set.copyOf(liveInvestigators);
        aliveNpcIds = java.util.Set.copyOf(aliveNpcIds);
        votes = java.util.Map.copyOf(votes);
    }
}
