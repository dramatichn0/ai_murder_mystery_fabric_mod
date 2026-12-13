package ru.detective.client;

import ru.detective.network.DetectivePayloads;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Ограниченное состояние представления для UI субтитров и журнала; живёт только на render-потоке. */
public final class DetectiveClientState {
    private static final int MAX_JOURNAL = 128;
    private static final int MAX_SUBTITLES_PER_NPC = 8;
    private static final Map<UUID, ArrayDeque<DetectivePayloads.Subtitle>> SUBTITLES = new LinkedHashMap<>();
    private static final Map<UUID, DetectivePayloads.NpcState> NPC_STATES = new LinkedHashMap<>();
    private static final ArrayDeque<DetectivePayloads.Journal> JOURNAL = new ArrayDeque<>();
    private static DetectivePayloads.Roster roster;
    private static DetectivePayloads.KickVotes kickVotes;
    private static final Map<Long, Integer> MARKS = new LinkedHashMap<>();
    private static final Map<String, Integer> TEXT_MARKS = new LinkedHashMap<>();
    private static final Map<String, Boolean> SELECTIONS = new LinkedHashMap<>();
    private static DetectivePayloads.Phase phase;
    private static DetectivePayloads.Alert alert;
    private static long alertUntil;
    private static int knownTestimonies;
    private static DetectivePayloads.SecretEnding secretEnding;

    public static void accept(DetectivePayloads.Subtitle subtitle) {
        if (subtitle.pageCount() < 1 || subtitle.pageCount() > 16 || subtitle.page() < 0
                || subtitle.page() >= subtitle.pageCount() || subtitle.endTick() <= subtitle.startTick()) return;
        if (subtitle.sentence().isBlank()) SUBTITLES.remove(subtitle.npcId());
        else {
            var lines = SUBTITLES.computeIfAbsent(subtitle.npcId(), key -> new ArrayDeque<>());
            for (var existing : lines) {
                if (existing.page() == subtitle.page() && existing.startTick() == subtitle.startTick()) {
                    lines.remove(existing);
                    break;
                }
            }
            lines.addLast(subtitle);
            while (lines.size() > MAX_SUBTITLES_PER_NPC) lines.removeFirst();
        }
    }

    public static void accept(DetectivePayloads.Phase value) {
        if (value.secondsRemaining() < 0 || value.secondsRemaining() > 86400) return;
        // Полоса таймера существует только после фактического старта игры (команда /start).
        if ("lobby".equals(value.phase()) || "loading".equals(value.phase())) {
            if (phase == null || !phase.phase().equals(value.phase()) || value.epoch() != phase.epoch()) phase = null;
            return;
        }
        phaseReceivedTick = currentWorldTick();
        if (phase == null || value.round() > phase.round()) {
            // Новый раунд: старые показания больше не относятся к делу.
            // Простая смена фазы внутри раунда журнал НЕ очищает — иначе к обвинению
            // игрок приходит с пустым списком собранных фактов.
            JOURNAL.clear(); MARKS.clear(); TEXT_MARKS.clear(); SELECTIONS.clear();
            roster = null; knownTestimonies = 0;
            phase = value;
        } else if (value.epoch() >= phase.epoch()) phase = value;
    }

    /** Мировой тик получения текущего пакета фазы, для локального отсчёта между обновлениями. */
    private static long phaseReceivedTick;

    private static long currentWorldTick() {
        var level = net.minecraft.client.Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime();
    }

    /** Секунд до конца фазы; локально уменьшается каждую секунду между пакетами фазы сервера. */
    public static int phaseSecondsRemaining() {
        if (phase == null) return 0;
        int elapsedTicks = (int) Math.max(0, currentWorldTick() - phaseReceivedTick);
        int elapsedSeconds = elapsedTicks / 20;
        return Math.max(0, phase.secondsRemaining() - elapsedSeconds);
    }

    public static void accept(DetectivePayloads.NpcState value) {
        if (value.displayName().isBlank() || value.displayName().length() > 64
                || value.text().length() > 600 || value.endTick() < 0) return;
        // Пустое состояние снимает статус с NPC; любое непустое состояние принимается.
        // Так клиенты синхронно показывают имя и все текстовые состояния NPC.
        if (value.state().isBlank()) NPC_STATES.remove(value.npcId());
        else NPC_STATES.put(value.npcId(), value);
    }

    public static void accept(DetectivePayloads.Journal value) {
        if (!value.publicEntry()) return;
        // Journal-пакет не зависит от epoch: показания живут внутри раунда,
        // аEpoch меняется на каждой границе фаз. Очистка — только на новом раунде
        // (см. accept(Phase)), иначе расхождения исчезают перед обвинением.
        if (!JOURNAL.isEmpty() && value.sequence() <= JOURNAL.getLast().sequence()) return;
        JOURNAL.addLast(value);
        if ("TESTIMONY".equals(value.eventType())) knownTestimonies++;
        while (JOURNAL.size() > MAX_JOURNAL) JOURNAL.removeFirst();
    }

    public static void accept(DetectivePayloads.Roster value) {
        if (phase != null && value.epoch() < phase.epoch()) return;
        if (value.ids().size() != value.names().size() || value.ids().size() != value.roles().size()
                || value.ids().size() != value.dead().size() || value.ids().size() > 64) return;
        roster = value;
    }
    public static void accept(DetectivePayloads.KickVotes value) {
        if (phase != null && value.epoch() < phase.epoch()) return;
        if (value.ids().size() != value.counts().size() || value.ids().size() > 64
                || value.counts().stream().anyMatch(count -> count < 0 || count > 2)) return;
        kickVotes = value;
    }
    public static void accept(DetectivePayloads.Alert value) {
        alert = value;
        alertUntil = System.currentTimeMillis() + 6000;
        if ("murder".equals(value.kind())) {
            try {
                var client = net.minecraft.client.Minecraft.getInstance();
                if (client.level != null && client.player != null) client.level.playLocalSound(client.player.blockPosition(),
                        ru.detective.DetectiveSounds.MUSIC_TRANSITION, net.minecraft.sounds.SoundSource.MASTER,
                        1.0F, 1.0F, false);
            } catch (Throwable ignored) { }
        }
    }
    public static void accept(DetectivePayloads.SecretEnding value) { secretEnding = value; }
    public static DetectivePayloads.SecretEnding secretEnding() { return secretEnding; }

    public static DetectivePayloads.Alert alert() {
        if (System.currentTimeMillis() > alertUntil) alert = null;
        return alert;
    }
    public static DetectivePayloads.Roster roster() { return roster; }
    public static int kickVoteCount(String npcId) {
        if (kickVotes == null) return 0;
        for (int i = 0; i < kickVotes.ids().size(); i++) if (kickVotes.ids().get(i).equals(npcId)) return kickVotes.counts().get(i);
        return 0;
    }
    public static int mark(long sequence) { return MARKS.getOrDefault(sequence, 0); }
    public static void cycleMark(long sequence, int direction) {
        if (sequence <= 0) return;
        int current = mark(sequence);
        int next = direction > 0 ? (current == 1 ? 0 : 1) : (current == -1 ? 0 : -1);
        if (next == 0) MARKS.remove(sequence); else MARKS.put(sequence, next);
    }
    public static int textMark(String key) { return TEXT_MARKS.getOrDefault(key, 0); }
    public static void cycleTextMark(String key) {
        int next = switch (textMark(key)) { case 0 -> -1; case -1 -> 1; default -> 0; };
        if (next == 0) TEXT_MARKS.remove(key); else TEXT_MARKS.put(key, next);
    }
    public static boolean selected(String key) { return SELECTIONS.getOrDefault(key, false); }

    public static void prune(long worldTick) {
        SUBTITLES.values().forEach(lines -> lines.removeIf(line -> worldTick >= line.endTick()));
        SUBTITLES.values().removeIf(ArrayDeque::isEmpty);
        NPC_STATES.values().removeIf(state -> worldTick >= state.endTick());
    }

    public static List<DetectivePayloads.Subtitle> subtitles() {
        List<DetectivePayloads.Subtitle> all = new ArrayList<>();
        for (var lines : SUBTITLES.values()) all.addAll(lines);
        return List.copyOf(all);
    }
    public static DetectivePayloads.NpcState npcState(UUID npcId) { return NPC_STATES.get(npcId); }
    public static List<DetectivePayloads.Journal> journal() { return List.copyOf(JOURNAL); }
    public static int journalSize() { return knownTestimonies; }
    public static DetectivePayloads.Phase phase() { return phase; }
    public static long lastJournalSequence() { return JOURNAL.isEmpty() ? 0 : JOURNAL.getLast().sequence(); }
    public static void clear() { SUBTITLES.clear(); NPC_STATES.clear(); JOURNAL.clear(); MARKS.clear(); TEXT_MARKS.clear(); SELECTIONS.clear(); roster = null; kickVotes = null; phase = null; alert = null; alertUntil = 0; knownTestimonies = 0; secretEnding = null; }

    private DetectiveClientState() {}
}
