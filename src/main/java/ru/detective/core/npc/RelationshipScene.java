package ru.detective.core.npc;

import java.util.List;

/** Детерминированная неавторитетная фоновая сцена из заданных отношений NPC. */
public record RelationshipScene(String firstId, String secondId,
                               int score, String label, List<String> allowedFacts,
                               List<String> ambientLines) {
    public RelationshipScene {
        allowedFacts = List.copyOf(allowedFacts);
        ambientLines = List.copyOf(ambientLines);
    }

    public static RelationshipScene between(NpcProfile first, NpcProfile second) {
        int forward = first.relationships().getOrDefault(second.id(), 0);
        int reverse = second.relationships().getOrDefault(first.id(), 0);
        if (forward == 0 && reverse == 0) return null;
        // Отношение может быть задано с любой из сторон; отсутствующее встречное
        // значение наследуется, а не молча скрывает социальную связь.
        if (forward == 0) forward = reverse;
        if (reverse == 0) reverse = forward;
        int score = (forward + reverse) / 2;
        if (score == 0) return null;

        String label = score <= -60 ? "сильный конфликт" : score < 0 ? "напряжённые отношения"
                : score < 60 ? "приятельские отношения" : "близкие отношения";
        List<String> facts = List.of(
                "Отношения между " + first.name() + " и " + second.name() + ": " + label + ".",
                "Это только социальный контекст; он не подтверждает алиби и не указывает на виновность.");
        return new RelationshipScene(first.id(), second.id(), score, label,
                facts, ambientLines(score));
    }

    private static List<String> ambientLines(int score) {
        if (score <= -60) return List.of(
                "Я не спорю. Я просто объясняю, почему второй неправ.",
                "А я жду, когда это объяснение закончится. В прошлый раз оно было короче.");
        if (score < 0) return List.of(
                "Мы не ссоримся. Мы просто не согласны даже молча.",
                "Молчать я умею. Это некоторые даже молча умудряются спорить.");
        if (score < 60) return List.of(
                "Я ему доверяю. В разумных пределах и желательно под присмотром.",
                "Я бы ответила, но вопрос был не мне.");
        return List.of(
                "Мы отлично сработались. Он даже иногда понимает мои намёки.",
                "Это был не намёк. Но спасибо, что заметил.");
    }
}
