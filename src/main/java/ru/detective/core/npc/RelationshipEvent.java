package ru.detective.core.npc;

import java.util.List;

/**
 * Осмысленная фоновая scenка: реплика одного NPC и логичный ответ другого.
 * Ответ всегда относится к сказанной фразе, а не берётся случайно из общего списка.
 */
public record RelationshipEvent(String text, String reply, int delta) {
    public static final List<RelationshipEvent> ALL = List.of(
            new RelationshipEvent("Ты опять не то сказал.", "Прости, я не хотел(а) тебя задеть.", -30),
            new RelationshipEvent("Я тебя вообще не звал.", "Тогда я не буду настаивать.", -40),
            new RelationshipEvent("От тебя пахнет ложью.", "Проверь ещё раз — я говорю как есть.", -35),
            new RelationshipEvent("Я бы на твоём месте помолчал(а).", "Иногда промолчать — тоже ответ.", -25),
            new RelationshipEvent("Не совай своё мнение в разговор.", "Я просто оценил(а) ситуацию.", -45),
            new RelationshipEvent("После вчерашнего я тебя не узнаю.", "Я и сам(а) не узнаю себя вчерашнего(ю).", -20),
            new RelationshipEvent("Ты сегодня молодец, правда.", "Спасибо, приятно слышать.", 40),
            new RelationshipEvent("Я тебе верю, садись ближе.", "Спасибо, я и сам(а) тянусь к тебе.", 45),
            new RelationshipEvent("Без тебя здесь было бы скучно.", "И без тебя было бы тихо.", 35),
            new RelationshipEvent("Ты единственный, кто меня понял.", "Я стараюсь слушать, а не осуждать.", 50),
            new RelationshipEvent("Давай держаться вместе.", "Договорились. Один за всех.", 30),
            new RelationshipEvent("Спасибо, что не предал(а).", "Я не из тех, кто предаёт своих.", 25),
            new RelationshipEvent("Странно тут сегодня, правда?", "Да, будто все чего-то не договаривают.", 0)
    );

    public RelationshipEvent {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("text");
        if (reply == null || reply.isBlank()) throw new IllegalArgumentException("reply");
        if (delta < -100 || delta > 100) throw new IllegalArgumentException("delta range");
    }
}
