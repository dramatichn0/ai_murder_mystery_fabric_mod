package ru.detective.core.game;

/** Итоговый результат; NONE, пока раунд идёт. */
public enum GameOutcome {
    NONE,
    INNOCENTS_WIN,
    KILLER_WIN,
    /** Игрок убрал всех мирных, но не нападшего: настоящий убийца остался неизвестным. */
    SECRET_KILLER_AT_LARGE,
    /** Игрок убрал нападшего: вечер спасён. */
    SECRET_SAVED,
    /** Погибли оба следователя: особняк уже не спасти. */
    SECRET_DOOMED
}
