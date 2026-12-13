package ru.detective.core.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Детерминированное состояние игры, привязанное к потоку, который его создал.
 * Часы возвращают монотонные наносекунды (обычно System.nanoTime).
 * Вызывайте tick регулярно: по истечении времени фаза сдвигается на одну, без накопления.
 * Асинхронная работа должна запоминать epoch() и отбрасывать результат при смене epoch.
 */
public final class DetectiveGame {
    public static final String ABSTAIN = "";
    /** Число ударов ножом, необходимое для победы невиновных в фазе охоты. */
    public static final int KILLER_HITS_TO_WIN = 4;
    /** Расследование после первой охоты длится втрое дольше стартового. */
    public static final int POST_HUNT_INVESTIGATION_MULTIPLIER = 3;

    private final GameRules rules;
    private final LongSupplier clock;
    private final Thread owner = Thread.currentThread();
    private final LinkedHashSet<UUID> liveInvestigators = new LinkedHashSet<>();
    private final LinkedHashSet<String> aliveNpcIds = new LinkedHashSet<>();
    private final LinkedHashMap<UUID, String> votes = new LinkedHashMap<>();
    private final Set<UUID> accusationRequests = new HashSet<>();
    private final Set<UUID> capturedInvestigators = new HashSet<>();
    private final List<GameEvent> events = new ArrayList<>();
    private String killerNpcId;
    private GamePhase phase = GamePhase.LOBBY;
    private GameOutcome outcome = GameOutcome.NONE;
    private long epoch;
    private long round;
    private long phaseStartedNanos;
    private long eventSequence;
    private int wrongfulExiles;
    private int huntBudgetUsed;
    private int killerHits;

    public DetectiveGame(GameRules rules, LongSupplier clock) {
        this.rules = Objects.requireNonNull(rules, "rules");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Полная валидация сетапа до изменения любого состояния. ID NPC стабильны и непусты. */
    public void start(Collection<UUID> investigators, Collection<String> npcIds, String killerNpcId) {
        checkThread();
        requirePhase(GamePhase.LOBBY);
        Objects.requireNonNull(investigators, "investigators");
        Objects.requireNonNull(npcIds, "npcIds");
        List<UUID> players = List.copyOf(investigators);
        List<String> npcs = List.copyOf(npcIds);
        if (players.size() != 2 || new HashSet<>(players).size() != 2) {
            throw new IllegalArgumentException("Нужны ровно два различных следователя");
        }
        if (npcs.size() != rules.npcCount() || new HashSet<>(npcs).size() != npcs.size()
                || npcs.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Нужны " + rules.npcCount() + " различных непустых ID NPC");
        }
        if (killerNpcId == null || !npcs.contains(killerNpcId)) {
            throw new IllegalArgumentException("Убийца должен быть в составе NPC");
        }
        long now = clock.getAsLong();
        this.killerNpcId = killerNpcId;
        liveInvestigators.addAll(players);
        npcs.stream().sorted().forEach(aliveNpcIds::add);
        enterPhase(GamePhase.LOADING, now);
        record("STARTED", "", "Ожидание готовности");
    }

    /** Таймер расследования запускает только явный сигнал готовности. */
    public void ready() {
        checkThread();
        requirePhase(GamePhase.LOADING);
        beginInvestigation(clock.getAsLong());
    }

    public void tick() {
        checkThread();
        long now = clock.getAsLong();
        switch (phase) {
            case INVESTIGATION -> {
                if (expired(now, investigationLimitSeconds())) beginMeeting(now);
            }
            case MEETING -> {
                if (expired(now, 20)) beginAccusation(now);
            }
            case ACCUSATION -> {
                if (expired(now, rules.accusationTimeoutSeconds())) resolveAccusation(now);
            }
            case PUNISHMENT -> {
                if (expired(now, rules.punishmentSeconds())) endPunishment(now);
            }
            case NO_DECISION -> {
                if (expired(now, 20)) endNoDecision(now);
            }
            case HUNT -> {
                // Охота после обвинения убийцы — бесконечный чейз: заканчивается
                // только ударами ножа по охотнику или смертью обоих следователей.
                if (!huntIsRevenge && expired(now, rules.huntSeconds())) finishHunt(now);
            }
            default -> { /* LOBBY, LOADING и RESULTS не переходят по времени сами. */ }
        }
    }

    /**
     * Лимит фазы расследования: первое расследование — штатные 60 с,
     * последующие (между голосованиями и охотой) — вдвое дольше.
     */
    public int investigationLimitSeconds() {
        checkThread();
        // По лору обход = охота: первое расследование спокойное и короткое,
        // после первой охоты жильцы напуганы — времени даётся втрое больше.
        return round <= 1 ? rules.investigationSeconds()
                : rules.investigationSeconds() * POST_HUNT_INVESTIGATION_MULTIPLIER;
    }

    /** Досрочное обвинение начинается только когда его запросили все живые следователи. */
    public void requestAccusation(UUID investigator) {
        checkThread();
        requirePhase(GamePhase.INVESTIGATION);
        requireLivingInvestigator(investigator);
        accusationRequests.add(investigator);
        if (accusationRequests.containsAll(liveInvestigators)) beginAccusation(clock.getAsLong());
    }

    /** Голос можно менять до консенсуса; пустая строка — явное воздержание. */
    public void vote(UUID investigator, String npcId) {
        checkThread();
        requirePhase(GamePhase.ACCUSATION);
        requireLivingInvestigator(investigator);
        Objects.requireNonNull(npcId, "Используйте abstain(), а не null-голос");
        if (!ABSTAIN.equals(npcId) && !aliveNpcIds.contains(npcId)) {
            throw new IllegalArgumentException("Обвинить можно только живого NPC");
        }
        votes.put(investigator, npcId);
        record("VOTED", investigator.toString(), npcId);
        if (hasUnanimousVote()) resolveAccusation(clock.getAsLong());
    }

    public void abstain(UUID investigator) {
        vote(investigator, ABSTAIN);
    }

    /** Захват — единственный штатный способ устранить следователя; расходует бюджет охоты. */
    public void captureInvestigator(UUID investigator) {
        checkThread();
        requirePhase(GamePhase.HUNT);
        requireLivingInvestigator(investigator);
        if (huntBudgetUsed >= rules.huntBudget()) {
            throw new IllegalStateException("Бюджет устранений на охоте исчерпан");
        }
        liveInvestigators.remove(investigator);
        capturedInvestigators.add(investigator);
        huntBudgetUsed++;
        record("INVESTIGATOR_CAPTURED", investigator.toString(), "");
        checkVictory(clock.getAsLong());
    }

    /**
     * Число ударов ножом по убийце в текущей охоте.
     * Сбрасывается при входе в охоту, начале расследования и полной остановке игры.
     */
    public int killerHits() {
        checkThread();
        return killerHits;
    }

    /**
     * Фиксирует удар по убийце: только во время охоты. Четвёртый удар завершает игру
     * победой невиновных. Повторные вызовы вне фазы HUNT ничего не меняют.
     *
     * @return true, если удар был засчитан
     */
    public boolean hitKiller() {
        checkThread();
        if (phase != GamePhase.HUNT) return false;
        killerHits++;
        record("KILLER_HIT", "", Integer.toString(killerHits));
        if (killerHits >= KILLER_HITS_TO_WIN) {
            // Если игрок заранее убрал всех мирных — секретная концовка «спас вечер»,
            // иначе обычная победа невиновных.
            GameOutcome win = playerNpcKills > 0
                    ? GameOutcome.SECRET_SAVED : GameOutcome.INNOCENTS_WIN;
            finish(win, clock.getAsLong(), "Убийца убит ударами ножа (" + killerHits + ")");
        }
        return true;
    }

    /**
     * Игрок убрал бота ножом во время охоты. Убийца учитывается отдельно
     * ({@link #hitKiller()}), здесь считаются только мирные.
     */
    public void playerKilledNpc(String npcId, boolean killer) {
        checkThread();
        if (phase != GamePhase.HUNT || !aliveNpcIds.contains(npcId)) return;
        aliveNpcIds.remove(npcId);
        if (killer) return; // удар по убийце идёт через hitKiller() и не снимает alive
        playerNpcKills++;
        record("NPC_KILLED", npcId, "player");
        // Если живых следователей уже нет — оба погибли → секретная концовка.
        if (liveInvestigators.isEmpty()) {
            finish(GameOutcome.SECRET_DOOMED, clock.getAsLong(), "Оба следователя погибли");
        }
    }

    /** True, когда в живых остался только убийца (или никого). */
    public boolean allInnocentsGone() {
        checkThread();
        long innocentNpcs = aliveNpcIds.stream().filter(id -> !id.equals(killerNpcId)).count();
        return innocentNpcs == 0 && liveInvestigators.isEmpty();
    }

    /** Секретная концовка: мирные устранены, а нападший остался на свободе. */
    public void finishKillerAtLarge() {
        checkThread();
        if (phase != GamePhase.HUNT) return;
        finish(GameOutcome.SECRET_KILLER_AT_LARGE, clock.getAsLong(),
                "Все мирные устранены, настоящий убийца неизвестен");
    }

    /** Итог для экрана: сколько человек убрал игрок и сколько ошибок сделало следствие. */
    public int playerNpcKills() { checkThread(); return playerNpcKills; }
    public int mistakes() { checkThread(); return wrongfulExiles + innocentNpcDeaths; }
    public boolean huntIsRevenge() { checkThread(); return huntIsRevenge; }

    /** Фиксирует убийство NPC, разрешённое серверным миром во время охоты. */
    public boolean killNpcDuringHunt(String npcId) {
        checkThread();
        requirePhase(GamePhase.HUNT);
        Objects.requireNonNull(npcId, "npcId");
        if (huntBudgetUsed >= rules.huntBudget() || !aliveNpcIds.contains(npcId)
                || npcId.equals(killerNpcId)) return false;
        aliveNpcIds.remove(npcId);
        huntBudgetUsed++;
        innocentNpcDeaths++;
        record("NPC_KILLED", npcId, "hunter");
        return true;
    }

    /** Записывает комнату и координаты убийства NPC, разрешённого в мире. */
    public void recordNpcKillLocation(String npcId, String roomName, int x, int y, int z) {
        checkThread();
        Objects.requireNonNull(npcId, "npcId");
        if (phase != GamePhase.HUNT || aliveNpcIds.contains(npcId))
            throw new IllegalStateException("Место убийства можно записать только для устранённого NPC во время охоты");
        if (roomName == null || roomName.isBlank() || roomName.length() > 96
                || Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000 || y < -2048 || y > 2048)
            throw new IllegalArgumentException("Некорректное место убийства");
        recordPublicEvent("CLUE_FOUND", "crime_scene:" + npcId,
                "Тело найдено: " + roomName + " (" + x + ", " + y + ", " + z + ").");
    }

    /** Админ-управление: выполняет следующую штатную границу фаз вместе с её побочными эффектами. */
    public void skipPhase() {
        checkThread();
        long now = clock.getAsLong();
        switch (phase) {
            case LOADING -> beginInvestigation(now);
            case INVESTIGATION -> beginMeeting(now);
            case MEETING -> beginAccusation(now);
            case ACCUSATION -> resolveAccusation(now);
            case PUNISHMENT -> endPunishment(now);
            case NO_DECISION -> endNoDecision(now);
            case HUNT -> finishHunt(now);
            default -> throw new IllegalStateException("Нельзя пропустить фазу " + phase);
        }
    }

    /**
     * Намеренно только вперёд для админ-управления. Произвольные прыжки/откаты
     * запрещены, чтобы принудительный переход не повторял изгнание, не оживлял
     * игрока и не сбрасывал бюджет охоты.
     * Граница фаз может вместо перехода завершить игру в RESULTS при выполнении условия победы.
     */
    public void forcePhase(GamePhase next) {
        checkThread();
        Objects.requireNonNull(next, "next");
        GamePhase allowed = switch (phase) {
            case LOADING, HUNT -> GamePhase.INVESTIGATION;
            case INVESTIGATION -> GamePhase.ACCUSATION;
            case MEETING -> GamePhase.ACCUSATION;
            case ACCUSATION -> nextAfterAccusation();
            case PUNISHMENT, NO_DECISION -> GamePhase.HUNT;
            default -> null;
        };
        if (next != allowed) throw new IllegalStateException("Нельзя переключить " + phase + " в " + next);
        skipPhase();
    }

    /** Полный сброс игры и журнала; epoch и нумерация событий остаются монотонными. */
    public void stop() {
        checkThread();
        long now = clock.getAsLong();
        liveInvestigators.clear();
        aliveNpcIds.clear();
        votes.clear();
        accusationRequests.clear();
        capturedInvestigators.clear();
        events.clear();
        killerNpcId = null;
        outcome = GameOutcome.NONE;
        round = 0;
        wrongfulExiles = 0;
        huntBudgetUsed = 0;
        killerHits = 0;
        playerNpcKills = 0;
        innocentNpcDeaths = 0;
        huntIsRevenge = false;
        lastExileWasWrongful = false;
        enterPhase(GamePhase.LOBBY, now);
    }

    public GameSnapshot snapshot() {
        checkThread();
        long elapsed = (phase == GamePhase.LOBBY || phase == GamePhase.RESULTS)
                ? 0 : Math.max(0, clock.getAsLong() - phaseStartedNanos) / 1_000_000_000L;
        return new GameSnapshot(epoch, round, phase, outcome, elapsed, innocentCount(),
                aliveNpcIds.size(), wrongfulExiles, huntBudgetUsed, rules.huntBudget(),
                liveInvestigators, aliveNpcIds, votes,
                playerNpcKills, wrongfulExiles + innocentNpcDeaths, !huntIsRevenge);
    }

    public List<GameEvent> journal() {
        checkThread();
        return List.copyOf(events);
    }

    public long epoch() {
        checkThread();
        return epoch;
    }

    /** Явный привилегированный доступ. Никогда не включать это значение в публичные снапшоты и сообщения. */
    public String adminKillerNpcId() {
        checkThread();
        return killerNpcId;
    }

    public GameRules rules() {
        checkThread();
        return rules;
    }

    public boolean isLivingInvestigator(UUID id) {
        checkThread();
        return liveInvestigators.contains(id);
    }

    public Set<UUID> capturedInvestigators() {
        checkThread();
        return Set.copyOf(capturedInvestigators);
    }

    public boolean isNpcAlive(String id) {
        checkThread();
        return aliveNpcIds.contains(id);
    }

    /** Записывает ограниченное публичное событие, порождённое взаимодействием в мире. */
    public void recordPublicEvent(String type, String subject, String detail) {
        checkThread();
        if (type == null || type.isBlank() || type.length() > 64 || subject == null || subject.length() > 128
                || detail == null || detail.length() > 600) throw new IllegalArgumentException("Некорректное событие дела");
        record(type, subject, detail);
    }

    /** Публикует найденное расхождение показаний как улику. */
    public void reportContradiction(String key, String detail) {
        checkThread();
        recordPublicEvent("CONTRADICTION", key, detail);
    }

    /** Записывает публичную реплику NPC; автор — стабильный id профиля NPC. */
    public void recordTestimony(String npcId, String detail) {
        checkThread();
        if (phase != GamePhase.INVESTIGATION || !aliveNpcIds.contains(npcId)
                || detail == null || detail.isBlank() || detail.length() > 600
                || npcId.toLowerCase(java.util.Locale.ROOT).contains("killer")
                || detail.toLowerCase(java.util.Locale.ROOT).contains("killer:secret"))
            throw new IllegalArgumentException("Некорректное показание NPC");
        events.add(new GameEvent(++eventSequence, epoch, round, phase, "TESTIMONY", npcId, detail, "NPC"));
    }

    private void beginInvestigation(long now) {
        // Раунды считаются с единицы: первое расследование — раунд 1, а не 0.
        round++;
        votes.clear();
        accusationRequests.clear();
        huntBudgetUsed = 0;
        killerHits = 0;
        playerNpcKills = 0;
        innocentNpcDeaths = 0;
        huntIsRevenge = false;
        enterPhase(GamePhase.INVESTIGATION, now);
        checkVictory(now);
    }

    private void beginAccusation(long now) {
        votes.clear();
        accusationRequests.clear();
        lastExileWasWrongful = false;
        enterPhase(GamePhase.ACCUSATION, now);
    }

    private void beginMeeting(long now) {
        votes.clear();
        accusationRequests.clear();
        enterPhase(GamePhase.MEETING, now);
    }

    private boolean hasUnanimousVote() {
        return !liveInvestigators.isEmpty() && votes.keySet().containsAll(liveInvestigators)
                && new HashSet<>(votes.values()).size() == 1;
    }

    private void resolveAccusation(long now) {
        if (hasUnanimousVote()) {
            String target = votes.values().iterator().next();
            if (!ABSTAIN.equals(target)) {
                aliveNpcIds.remove(target);
                record("NPC_EXILED", target, "");
                if (target.equals(killerNpcId)) {
                    // Личность убийцы не попадает в публичный журнал.
                    record("KILLER_REVEALED", "", "");
                    // Изгнание убийцы начинает бесконечный чейз: игроки должны
                    // добить охотника ножом, пока сами не погибли.
                    huntIsRevenge = true;
                    enterHunt(now);
                    return;
                }
                wrongfulExiles++;
                // Невиновный изгнан — сначала проверяем победу (0 ошибок = сразу RESULTS).
                if (checkVictory(now)) return;
                lastExileWasWrongful = true;
                enterPhase(GamePhase.PUNISHMENT, now);
                return;
            }
        }
        votes.clear();
        if (checkVictory(now)) return;
        // Никого не изгнали: даём 20 секунд на фразу «не смогли определиться»,
        // боты в это время уже получают цели и разбегаются по комнатам.
        enterPhase(GamePhase.NO_DECISION, now);
    }

    /** Единая точка входа в охоту: счётчики ударов и бюджета начинаются заново. */
    private void enterHunt(long now) {
        killerHits = 0;
        huntBudgetUsed = 0;
        playerNpcKills = 0;
        innocentNpcDeaths = 0;
        enterPhase(GamePhase.HUNT, now);
    }

    /** 20 секунд прошли — начинается охота без изгнанного. */
    private void endNoDecision(long now) {
        enterHunt(now);
    }

    /** Куда переходить после голосования: в наказание, если только что изгнали невиновного. */
    private GamePhase nextAfterAccusation() {
        return lastExileWasWrongful ? GamePhase.PUNISHMENT : GamePhase.NO_DECISION;
    }

    private boolean lastExileWasWrongful;
    /** Охота, начатая после успешного голосования за убийцу, идёт до смерти охотника. */
    private boolean huntIsRevenge;
    /** Сколько ботов убрал игрок ножом в текущей охоте (для секретных концовок). */
    private int playerNpcKills;
    /** Сколько мирных ботов погибло от «охотника» (ошибки следствия). */
    private int innocentNpcDeaths;

    private void endPunishment(long now) {
        lastExileWasWrongful = false;
        if (checkVictory(now)) return;
        enterHunt(now);
    }

    private void finishHunt(long now) {
        if (!checkVictory(now)) beginInvestigation(now);
    }

    /** Завершает охоту сразу после устранения жертвы (минуя ожидание таймера). */
    public void finishHuntEarly() {
        checkThread();
        if (phase != GamePhase.HUNT) return;
        finishHunt(clock.getAsLong());
    }

    private int innocentCount() {
        return aliveNpcIds.size() - (aliveNpcIds.contains(killerNpcId) ? 1 : 0)
                + liveInvestigators.size();
    }

    private boolean checkVictory(long now) {
        if (liveInvestigators.isEmpty() || wrongfulExiles > rules.mistakesAllowed()
                || innocentCount() <= rules.killerWinThreshold()) {
            // В чейзе после обвинения убийцы гибель обоих — особая концовка.
            GameOutcome loss = huntIsRevenge && liveInvestigators.isEmpty()
                    ? GameOutcome.SECRET_DOOMED : GameOutcome.KILLER_WIN;
            finish(loss, now, "Следователи проиграли");
            return true;
        }
        return false;
    }

    private void finish(GameOutcome result, long now, String reason) {
        outcome = result;
        votes.clear();
        accusationRequests.clear();
        enterPhase(GamePhase.RESULTS, now);
        record("FINISHED", result.name(), reason);
    }

    private void enterPhase(GamePhase next, long now) {
        phase = next;
        phaseStartedNanos = now;
        epoch++;
        record("PHASE_CHANGED", next.name(), "");
    }

    private boolean expired(long now, int seconds) {
        return now - phaseStartedNanos >= seconds * 1_000_000_000L;
    }

    private void record(String type, String subject, String detail) {
        events.add(new GameEvent(++eventSequence, epoch, round, phase, type, subject, detail,
                "TESTIMONY".equals(type) ? "PUBLIC" : "SYSTEM"));
    }

    private void requirePhase(GamePhase required) {
        if (phase != required) throw new IllegalStateException("Ожидалась фаза " + required + ", а была " + phase);
    }

    private void requireLivingInvestigator(UUID investigator) {
        if (!liveInvestigators.contains(Objects.requireNonNull(investigator, "investigator"))) {
            throw new IllegalArgumentException("Следователь не жив в этой игре");
        }
    }

    private void checkThread() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("DetectiveGame доступен только из создавшего его серверного потока");
        }
    }
}
