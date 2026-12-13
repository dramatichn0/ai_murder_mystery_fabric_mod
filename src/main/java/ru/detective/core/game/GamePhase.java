package ru.detective.core.game;

/** Публичные фазы детективного раунда. */
public enum GamePhase {
    LOBBY,
    LOADING,
    INVESTIGATION,
    MEETING,
    ACCUSATION,
    /** Наказание невиновного: изгнанный NPC заперт в спальне и упрекает игроков. */
    PUNISHMENT,
    /** Голоса не сошлись: 20 секунд на фразу «не смогли определиться», затем охота. */
    NO_DECISION,
    HUNT,
    RESULTS
}
