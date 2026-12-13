package ru.detective.core.npc;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Готовые вскрики NPC при обнаружении трупа. Без вызовов LLM — детерминированный запас фраз. */
public final class CorpseExclamations {
    public record Cry(String text, String emotion) {
        public Cry {
            if (text == null || text.isBlank() || text.length() > 240)
                throw new IllegalArgumentException("Пустая или слишком длинная реплика");
            if (emotion == null || emotion.isBlank()) throw new IllegalArgumentException("Пустая эмоция");
        }
    }

    private static final List<Cry> COMMON = List.of(
            new Cry("Ааа! Труп!", "fearful"),
            new Cry("О, боже! Он мёртв!", "fearful"),
            new Cry("Не подходите! Здесь тело!", "fearful"),
            new Cry("Эй... он не шевелится.", "surprised"),
            new Cry("Кто-нибудь, идите сюда! Труп!", "fearful"),
            new Cry("Боже мой... откуда он здесь?", "surprised"),
            new Cry("Стойте! Ничего не трогайте!", "angry"),
            new Cry("Он... он же мёртв, да?", "surprised"),
            new Cry("Уберите меня отсюда, я смотреть не могу!", "fearful"),
            new Cry("Ну вот... теперь и у нас труп.", "sad"),
            new Cry("Вызывайте полицию. Быстро!", "fearful"),
            new Cry("Тише... может, он ещё жив?", "suspicious")
    );

    /** Индивидуальные реплики по id профиля; остальные используют общий набор. */
    private static final Map<String, List<Cry>> BY_PROFILE = Map.of(
            "npc_1", List.of(new Cry("Простите... но это тело. Нужно позвать полицию.", "fearful"),
                    new Cry("Я не прикасалась. Клянусь.", "sad")),
            "npc_2", List.of(new Cry("Чёрт! Кто тут испортил человека?", "angry"),
                    new Cry("Ну, отличного дня не будет.", "disgusted")),
            "npc_3", List.of(new Cry("Он мёртв. Не двигайте его — вызывайте помощь.", "sad"),
                    new Cry("Пульса нет. Я врач, я вижу.", "neutral")),
            "npc_4", List.of(new Cry("Тело. В этой комнате. Я на посту.", "neutral"),
                    new Cry("Я видел. Никого не впускайте.", "suspicious")),
            "npc_5", List.of(new Cry("Ого! У нас труп! Это... нет, не для статьи!", "surprised"),
                    new Cry("Сейчас же позвоните — нет, вызовите скорую!", "fearful")),
            "npc_6", List.of(new Cry("Он не ответил. Он бы ответил.", "sad"),
                    new Cry("Я не заходил сюда раньше.", "suspicious")),
            "npc_7", List.of(new Cry("Боже мой! Кто это здесь оставил?", "fearful"),
                    new Cry("На кухне порядок был. А тут — нет.", "disgusted")),
            "npc_8", List.of(new Cry("Я не видел! Я просто зашёл — и труп!", "fearful"),
                    new Cry("Я же говорил, что время пошло не так...", "fearful"))
    );

    private CorpseExclamations() {}

    /** Случайный вскрик для профиля. */
    public static Cry pick(String profileId) {
        List<Cry> pool = BY_PROFILE.getOrDefault(profileId, COMMON);
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }
}
