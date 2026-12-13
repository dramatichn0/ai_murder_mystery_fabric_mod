package ru.detective.core.casefile;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Только для сервера сгенерированное дело. killerId и истину не отправлять в пакеты и публичные снапшоты. */
public record CaseFile(String id, String killerId,
                       Map<String, List<Fact>> knowledge, Set<String> truthFactIds,
                       List<Fact> investigationFacts, KillerPattern killerPattern) {
    public CaseFile {
        knowledge = knowledge.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, e -> List.copyOf(e.getValue())));
        truthFactIds = Set.copyOf(truthFactIds);
        investigationFacts = List.copyOf(investigationFacts);
        if (killerPattern == null) killerPattern = KillerPattern.forCase(id, killerId);
    }

    /** Публичное показание/заметка расследования, а не всеведущая истина дела. */
    public record Fact(String id, String text, boolean verified) {}
}
