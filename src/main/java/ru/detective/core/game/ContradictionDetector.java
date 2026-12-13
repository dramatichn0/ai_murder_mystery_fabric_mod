package ru.detective.core.game;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Серверное сопоставление показаний по одному и тому же ключу факта.
 *
 * <p>Убийца заявляет ложное алиби ({@link Polarity#CLAIM}), а свидетель или другой
 * жилец опровергает его ({@link Polarity#REFUTE}). Два разных NPC, заявившие
 * противоположные версии об одном факте, образуют расхождение — улику, по которой
 * вычисляется лжец. Класс чистый и не зависит от Minecraft, поэтому покрыт тестами.
 */
public final class ContradictionDetector {
    public enum Polarity { CLAIM, REFUTE }

    /** Одно зафиксированное показание об общем факте. */
    public record Claim(String key, String npcId, String text, Polarity polarity) {
        public Claim {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(npcId, "npcId");
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(polarity, "polarity");
            if (key.isBlank() || npcId.isBlank() || text.isBlank())
                throw new IllegalArgumentException("Пустое показание");
        }
    }

    /** Пара несовместимых показаний: утверждение и опровержение. */
    public record Conflict(Claim claim, Claim refutation) {}

    private final Map<String, List<Claim>> byKey = new LinkedHashMap<>();
    private final Map<String, Boolean> reported = new LinkedHashMap<>();

    /**
     * Регистрирует показание.
     *
     * @return найденное расхождение ровно в момент появления второй incompatible-версии;
     *         повторные и одинаковые показания одного NPC расхождением не считаются.
     */
    public Conflict register(Claim claim) {
        List<Claim> known = byKey.computeIfAbsent(claim.key(), key -> new ArrayList<>());
        if (known.stream().anyMatch(c -> c.npcId().equals(claim.npcId()) && c.polarity() == claim.polarity()))
            return null;

        Claim opposite = known.stream()
                .filter(c -> c.polarity() != claim.polarity() && !c.npcId().equals(claim.npcId()))
                .findFirst().orElse(null);
        known.add(claim);
        if (opposite == null) return null;

        Conflict conflict = claim.polarity() == Polarity.CLAIM
                ? new Conflict(claim, opposite)
                : new Conflict(opposite, claim);
        String id = claim.key() + "|" + conflict.claim().npcId() + "|" + conflict.refutation().npcId();
        return reported.putIfAbsent(id, Boolean.TRUE) == null ? conflict : null;
    }

    public void reset() {
        byKey.clear();
        reported.clear();
    }
}
