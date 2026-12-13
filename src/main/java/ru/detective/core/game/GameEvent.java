package ru.detective.core.game;

/** Публичная запись журнала с добавлением в конец. Скрытой ролевой информации не содержит. */
public record GameEvent(long sequence, long epoch, long round, GamePhase phase,
                        String type, String subject, String detail, String sourceKind) {
}
