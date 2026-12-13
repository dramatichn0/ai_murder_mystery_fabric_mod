package ru.detective.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import ru.detective.DetectiveMod;
import ru.detective.core.casefile.CaseFile;
import ru.detective.core.npc.NpcProfile;
import ru.detective.network.DetectivePayloads;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Ограниченная история диалогов NPC с проверкой epoch и онлайн-игрока перед применением асинхронного ответа. */
public final class DialogueService implements AutoCloseable {
    private final ExecutorService worker = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "detective-dialogue"); t.setDaemon(true); return t;
    });
    private final Map<String, ArrayDeque<Map<String, String>>> history = new HashMap<>();
    private TtsPlaybackService tts;

    public void bindTts(TtsPlaybackService tts) { this.tts = tts; }

    public boolean hasSpoken(String npcId, UUID playerId) {
        return history.containsKey(npcId + ":" + playerId);
    }

    public void ask(MinecraftServer server, ServerPlayer player, Entity npc, NpcProfile profile,
                    List<CaseFile.Fact> allowedFacts, String question) {
        String trimmed = question == null ? "" : question.strip();
        if (trimmed.isEmpty() || trimmed.length() > 2000) throw new IllegalArgumentException("Вопрос должен содержать 1..2000 символов");
        long epoch = DetectiveMod.game().epoch();
        String key = profile.id() + ":" + player.getUUID();
        List<Map<String, String>> past = history.computeIfAbsent(key, ignored -> new ArrayDeque<>())
                .stream().skip(Math.max(0, history.get(key).size() - 4)).toList();
        UUID playerId = player.getUUID();
        player.sendSystemMessage(Component.literal(profile.name() + " обдумывает ответ…"));
        var npcEntity = npc instanceof NpcHumanEntity human ? human : null;
        if (npcEntity != null) {
                    long endTick = npcEntity.level().getGameTime() + 20 * 120L;
            broadcastNpcState(server, npcEntity, new DetectivePayloads.NpcState(npcEntity.getUUID(), profile.name(), "thinking", "думает..", endTick));
        }
        remember(key, "user", trimmed);
        worker.submit(() -> {
            JsonObject response = null;
            try {
                var sidecar = DetectiveMod.sidecar();
                if (sidecar != null && sidecar.ready()) {
                    JsonObject request = new JsonObject();
                    request.addProperty("text", trimmed);
                    request.addProperty("npc_name", profile.name());
                    request.addProperty("persona", profile.persona());
                    JsonArray facts = new JsonArray();
                    for (CaseFile.Fact fact : allowedFacts) {
                        JsonObject item = new JsonObject(); item.addProperty("id", fact.id()); item.addProperty("text", fact.text()); facts.add(item);
                    }
                    request.add("allowed_facts", facts);
                    JsonArray turns = new JsonArray();
                    for (Map<String, String> turn : past) {
                        JsonObject item = new JsonObject(); item.addProperty("role", turn.get("role")); item.addProperty("text", turn.get("text")); turns.add(item);
                    }
                    request.add("history", turns);
                    request.addProperty("request_id", UUID.randomUUID().toString().replace("-", ""));
                    response = postDialogue(sidecar, request);
                }
            } catch (Exception e) {
                DetectiveMod.LOGGER.warn("Диалог NPC перешёл в безопасный fallback: {}", e.toString());
            }
            JsonObject result = response;
            server.execute(() -> {
                if (DetectiveMod.game() == null || DetectiveMod.game().epoch() != epoch) {
                    clearNpcStateForce(server, npcEntity, profile.name());
                    return;
                }
                ServerPlayer live = server.getPlayerList().getPlayer(playerId);
                if (live == null) {
                    clearNpcState(server, npcEntity, profile.name());
                    return;
                }
                if (npcEntity == null || !npcEntity.isAlive()) {
                    clearNpcStateForce(server, npcEntity, profile.name());
                    return;
                }
                if (DetectiveMod.game().snapshot().phase() != ru.detective.core.game.GamePhase.INVESTIGATION) {
                    clearNpcState(server, npcEntity, profile.name());
                    live.sendSystemMessage(Component.literal("Допрос завершён: фаза расследования уже закончилась."));
                    return;
                }
                List<String> lines = extract(result, allowedFacts);
                UUID npcId = npc.getUUID();
                java.util.List<String> spoken = new ArrayList<>();
                java.util.List<String> spokenEmotions = new ArrayList<>();
                boolean realAnswer = result != null && (!result.has("fallback") || !result.get("fallback").getAsBoolean());
                // Границы предложений сохраняем для истории диалога, но TTS передаём ответ целиком.
                for (int page = 0; page < lines.size(); page++) {
                    if (realAnswer) remember(key, "assistant", lines.get(page));
                    spoken.add(lines.get(page));
                    spokenEmotions.add(responseEmotion(result, page));
                }
                String joined = String.join(" ", spoken);
                var viewers = server.getPlayerList().getPlayers().stream()
                        .filter(viewer -> viewer.level() == live.level()
                                && viewer.distanceToSqr(npc) <= 24 * 24
                                && DetectiveMod.game().isLivingInvestigator(viewer.getUUID()))
                        .toList();

                // Весь вывод (журнал, чат, рамка, статус) — ОДНОЙ ПАЧКОЙ в момент
                // реального старта звука. До готовности TTS висит только «думает...».
                Runnable emitAnswer = () -> {
                    if (!spoken.isEmpty()) {
                        if (DetectiveMod.game() == null || DetectiveMod.game().epoch() != epoch
                                || !npcEntity.isAlive()) return;
                        DetectiveMod.recordTestimony(profile.id(), joined);
                        // Держим реплику в рамочке чуть дольше: 5..24 с.
                        int seconds = Math.max(5, Math.min(24, joined.length() / 14 + 5));
                        long until = npcEntity.level().getGameTime() + seconds * 20L;
                        String location = ru.detective.core.casefile.MansionRoom.chatNameAt(
                                npcEntity.getX(), npcEntity.getY(), npcEntity.getZ());
                        Component answerLine = Component.empty()
                                .append(Component.literal("[" + location + "]")
                                        .withStyle(net.minecraft.ChatFormatting.GRAY))
                                .append(Component.literal(" " + profile.name() + ": " + joined));
                        for (ServerPlayer viewer : viewers) viewer.sendSystemMessage(answerLine);
                        DetectivePayloads.Subtitle subtitle = new DetectivePayloads.Subtitle(npcId,
                                profile.name(), joined,
                                spokenEmotions.size() > 0 ? spokenEmotions.get(0) : "neutral",
                                0, 1, npcEntity.level().getGameTime(), until);
                        for (ServerPlayer viewer : viewers) ServerPlayNetworking.send(viewer, subtitle);
                        long now = npcEntity.level().getGameTime();
                        broadcastNpcState(server, npcEntity, new DetectivePayloads.NpcState(npcId,
                                profile.name(), "speaking", "говорит..", now + 20 * 60L));
                    }
                };

                // Синтез идёт в фоне; как только TTS готов и начинает играть —
                // onPlaybackStart выбрасывает всю пачку. Ветка без TTS — сразу.
                if (tts != null && !spoken.isEmpty() && joined.length() <= 600) {
                    tts.speakSentences(npcEntity, spoken, profile.speaker(), spokenEmotions, viewers,
                            emitAnswer,
                            () -> server.execute(() -> {
                                if (DetectiveMod.game() == null || DetectiveMod.game().epoch() != epoch
                                        || !npcEntity.isAlive()) {
                                    clearNpcStateForce(server, npcEntity, profile.name());
                                    return;
                                }
                                clearNpcState(server, npcEntity, profile.name());
                            }));
                } else {
                    emitAnswer.run();
                    clearNpcState(server, npcEntity, profile.name());
                }
            });
        });
    }

    /** Все статусы идут всем клиентам через общую точку рассылки мода. */
    private void broadcastNpcState(MinecraftServer server, NpcHumanEntity npc, DetectivePayloads.NpcState state) {
        DetectiveMod.broadcastNpcStatus(npc, state.state(), state.text(), state.endTick());
    }

    /** Сброс статуса возвращает NPC к постоянному имени, а не удаляет табличку. */
    private void clearNpcState(MinecraftServer server, NpcHumanEntity npc, String displayName) {
        DetectiveMod.broadcastNpcStatus(npc, "idle", "", Long.MAX_VALUE);
    }

    /** Снимает индикатор даже у мёртвого NPC. */
    private void clearNpcStateForce(MinecraftServer server, NpcHumanEntity npc, String displayName) {
        DetectiveMod.broadcastNpcStatus(npc, "idle", "", Long.MAX_VALUE);
    }

    private JsonObject postDialogue(ru.detective.runtime.SidecarProcess sidecar, JsonObject request)
            throws java.io.IOException, InterruptedException {
        // Устаревший ответ хуже честного fallback: не ждём, когда вопрос станет неактуальным.
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        while (true) {
            try {
                return sidecar.post("/v1/dialogue", request, Duration.ofSeconds(40));
            } catch (java.io.IOException e) {
                if (!e.getMessage().contains("HTTP 429") || System.nanoTime() >= deadline) throw e;
                Thread.sleep(1000);
            }
        }
    }

    private String responseEmotion(JsonObject response, int page) {
        if (response == null || !response.has("sentences") || !response.get("sentences").isJsonArray()) return "neutral";
        var sentences = response.getAsJsonArray("sentences");
        if (page >= sentences.size() || !sentences.get(page).isJsonObject()) return "neutral";
        var sentence = sentences.get(page).getAsJsonObject();
        return sentence.has("emotion") ? sentence.get("emotion").getAsString() : "neutral";
    }

    private List<String> extract(JsonObject response, List<CaseFile.Fact> facts) {
        if (response != null && response.has("sentences") && response.get("sentences").isJsonArray()) {
            java.util.Set<String> allowed = facts.stream().map(CaseFile.Fact::id).collect(java.util.stream.Collectors.toSet());
            List<String> out = new ArrayList<>();
            var array = response.getAsJsonArray("sentences");
            if (array.size() > 3) return fallback();
            for (var element : array) {
                if (!element.isJsonObject()) return fallback();
                JsonObject sentence = element.getAsJsonObject();
                if (!sentence.has("text") || !sentence.get("text").isJsonPrimitive()
                        || !sentence.has("fact_ids") || !sentence.get("fact_ids").isJsonArray()) return fallback();
                String text = sentence.get("text").getAsString();
                if (text.isBlank() || text.length() > 600) return fallback();
                for (var factId : sentence.getAsJsonArray("fact_ids"))
                    if (!factId.isJsonPrimitive() || !allowed.contains(factId.getAsString())) return fallback();
                if (sentence.getAsJsonArray("fact_ids").isEmpty()
                        && !text.equals("Я не знаю.") && !text.equals("Мне об этом ничего не известно.")) return fallback();
                // Повтор — не речь: одинаковые предложения схлопываются в одно.
                if (!out.contains(text)) out.add(text);
            }
            if (!out.isEmpty()) return List.copyOf(out);
        }
        return fallback();
    }

    private List<String> fallback() {
        return List.of("Мне об этом ничего не известно.");
    }

    private void remember(String key, String role, String text) {
        ArrayDeque<Map<String, String>> turns = history.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        turns.addLast(Map.of("role", role, "text", text));
        while (turns.size() > 8) turns.removeFirst();
    }

    public void reset() { history.clear(); }

    @Override public void close() { worker.shutdownNow(); history.clear(); }
}
