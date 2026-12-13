package ru.detective.core.game;

/** Длительности задаются в секундах. Правила по умолчанию допускают одно ошибочное изгнание. */
public record GameRules(
        int investigationSeconds,
        int huntSeconds,
        int accusationTimeoutSeconds,
        int punishmentSeconds,
        int mistakesAllowed,
        int huntBudget,
        int killerWinThreshold,
        int npcCount) {

    public static final GameRules DEFAULT = new GameRules(60, 60, 40, 20, 1, 1, 3, 8);

    public GameRules(int investigationSeconds, int huntSeconds, int accusationTimeoutSeconds,
                     int mistakesAllowed, int huntBudget) {
        this(investigationSeconds, huntSeconds, accusationTimeoutSeconds, 20,
                mistakesAllowed, huntBudget, 3, 8);
    }

    public GameRules(int investigationSeconds, int huntSeconds, int accusationTimeoutSeconds,
                     int mistakesAllowed, int huntBudget, int killerWinThreshold, int npcCount) {
        this(investigationSeconds, huntSeconds, accusationTimeoutSeconds, 20,
                mistakesAllowed, huntBudget, killerWinThreshold, npcCount);
    }

    public GameRules {
        if (investigationSeconds <= 0 || huntSeconds <= 0 || accusationTimeoutSeconds <= 0
                || punishmentSeconds <= 0) {
            throw new IllegalArgumentException("Длительности всех фаз должны быть положительными");
        }
        if (mistakesAllowed < 0) {
            throw new IllegalArgumentException("mistakesAllowed не может быть отрицательным");
        }
        if (npcCount < 2) {
            throw new IllegalArgumentException("npcCount должен быть не меньше 2");
        }
        if (killerWinThreshold < 0) {
            throw new IllegalArgumentException("killerWinThreshold не может быть отрицательным");
        }
        if (huntBudget < 0 || huntBudget > npcCount + 1L) {
            throw new IllegalArgumentException("huntBudget должен быть от нуля до исходного числа невиновных");
        }
    }
}
