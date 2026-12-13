package ru.detective.core.casefile;

import java.util.List;

/** Только для сервера: детерминированная подача убийцы и архетип лжи; никогда не публичное доказательство. */
public record KillerPattern(Behavior behavior, Lie lie) {
    public enum Behavior { BLEND_IN, AVOID_WITNESS, OVERHELPFUL, DEFLECT, MINIMAL, CALM }
    public enum Lie { BORROWED_ALIBI }

    private static final List<Behavior> BEHAVIORS = List.of(Behavior.values());

    public static KillerPattern forCase(String caseId, String killerId) {
        int index = Math.floorMod((caseId + ":" + killerId).hashCode(), BEHAVIORS.size());
        return new KillerPattern(BEHAVIORS.get(index), Lie.BORROWED_ALIBI);
    }

    public String instruction() {
        return switch (behavior) {
            case BLEND_IN -> "Старайся выглядеть обычным жильцом особняка, но настойчиво отрицай неудобные наблюдения. Не меняй заданную ложную версию.";
            case AVOID_WITNESS -> "На вопросы о свидетеле отвечай резко и уклончиво, затем возвращайся к своей заданной версии.";
            case OVERHELPFUL -> "Слишком охотно предлагай подозреваемых и уверенно отрицай собственные неудобные встречи; не меняй ложную версию.";
            case DEFLECT -> "При прямом вопросе о своём алиби раздражайся, коротко отрицай обвинение и переводи разговор на другого NPC.";
            case MINIMAL -> "Отвечай коротко и чуть раздражённо; на прямой вопрос обязательно повторяй ту же заданную ложную версию.";
            case CALM -> "Сохраняй внешнее спокойствие, но будь чуть резче обычного; эмоция не должна выдавать роль или менять факты.";
        };
    }

    public String openingInstruction() {
        return switch (behavior) {
            case OVERHELPFUL -> "Начни с чрезмерной готовности помочь и уверенно отрицай, что видел что-либо подозрительное.";
            case DEFLECT -> "Начни с лёгкого раздражения, повтори заданную версию и переключи внимание на другого NPC.";
            case MINIMAL -> "Ответь коротко и слегка раздражённо, обязательно сообщив заданную версию алиби.";
            case CALM -> "Ответь сдержанно, но немного резче обычного; не признавайся.";
            case BLEND_IN -> "Говори обыденно, но уверенно отрицай неудобные наблюдения и придерживайся заданной версии.";
            case AVOID_WITNESS -> "Говори уклончиво и чуть агрессивнее, когда спрашивают о свидетеле; не меняй версию.";
        };
    }
}
