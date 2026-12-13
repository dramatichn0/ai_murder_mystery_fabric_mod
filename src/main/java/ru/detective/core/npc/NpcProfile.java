package ru.detective.core.npc;

import java.util.Map;

/** Редактируемый оператором профиль персонажа; ID стабильны между раундами. */
public record NpcProfile(String id, String name, String persona, String speaker,
                          Map<String, Integer> relationships) {
    /** Только профессия; поведение и стиль диалога задаются в персона, а не в ростере. */
    public String role() {
        String text = persona.strip();
        int end = text.indexOf('.');
        int semicolon = text.indexOf(';');
        if (end >= 0 && semicolon >= 0) end = Math.min(end, semicolon);
        else if (end < 0) end = semicolon;
        if (end >= 0) text = text.substring(0, end);
        text = text.strip().replaceFirst("(?iu)^(внимательная|внимательный|бывший|бывшая|спокойная|спокойный|ночной|энергичная|энергичный|молчаливый|молчаливая|уверенная|уверенный|тревожный|тревожная)\\s+", "");
        return text.strip();
    }

    public NpcProfile {
        if (id == null || !id.matches("[a-z0-9_]{1,32}")) throw new IllegalArgumentException("Некорректный id NPC");
        if (name == null || name.isBlank() || name.length() > 64) throw new IllegalArgumentException("Некорректное имя NPC");
        if (persona == null || persona.length() > 400) throw new IllegalArgumentException("Некорректная персона NPC");
        if (speaker == null || !java.util.Set.of("aiden", "dylan", "eric", "ono_anna", "ryan", "serena", "sohee", "uncle_fu", "vivian").contains(speaker))
            throw new IllegalArgumentException("Неизвестный голос Qwen CustomVoice");
        relationships = Map.copyOf(relationships == null ? Map.of() : relationships);
        if (relationships.values().stream().anyMatch(v -> v < -100 || v > 100)) throw new IllegalArgumentException("Отношения должны быть от -100 до 100");
    }
}
