package ru.detective.runtime;

import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import su.plo.slib.mod.entity.ModServerEntity;
import su.plo.voice.api.server.PlasmoVoiceServer;
import su.plo.voice.api.server.audio.line.ServerSourceLine;
import su.plo.voice.api.server.audio.provider.ArrayAudioFrameProvider;
import su.plo.voice.api.server.audio.source.AudioSender;
import su.plo.voice.api.server.audio.source.ServerEntitySource;
import su.plo.voice.api.server.audio.source.ServerDirectSource;
import su.plo.voice.proto.data.audio.codec.opus.OpusDecoderInfo;
import ru.detective.DetectiveMod;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Воспроизведение TTS через проверенный источник Plasmo. WAV строго PCM16/48к моно. */
public final class TtsPlaybackService implements AutoCloseable {
    private static final Duration TTS_BUSY_RETRY_WINDOW = Duration.ofSeconds(8);
    private static final long TTS_BUSY_RETRY_DELAY_MS = 250;

    /**
     * У sidecar один слот TTS-инференса. Все запросы синтеза идут через этот
     * единственный FIFO-исполнитель, чтобы запросы не конкурировали и не ловили 429 busy.
     */
    private final ExecutorService ttsWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "detective-tts-worker"); t.setDaemon(true); return t;
    });
    private final PlasmoVoiceServer voice;
    private final MinecraftServer server;
    private final Object addonOwner;
    private final Map<java.util.UUID, AudioSender> active = new java.util.concurrent.ConcurrentHashMap<>();
    private ServerSourceLine line;

    public TtsPlaybackService(PlasmoVoiceServer voice, MinecraftServer server, Object addonOwner) {
        this.voice = voice; this.server = server; this.addonOwner = addonOwner;
        this.line = voice.getSourceLineManager().createBuilder(addonOwner, "detective_npc", "Детектив", "", 100).build();
    }

    public void speakDirect(ServerPlayer target, String text) {
        if (target == null || text == null || text.isBlank() || text.length() > 200) return;
        ttsWorker.submit(() -> {
            try {
                JsonObject request = new JsonObject(); request.addProperty("text", text);
                request.addProperty("speaker", "serena"); request.addProperty("emotion", "sad");
                request.addProperty("voice_instruct", ""); request.addProperty("request_id", java.util.UUID.randomUUID().toString().replace("-", ""));
                JsonObject response = postTts(request, Duration.ofSeconds(90));
                if (!response.has("audio_base64")) return;
                short[] pcm = decodeWav(Base64.getDecoder().decode(response.get("audio_base64").getAsString()));
                server.execute(() -> playDirect(target, pcm));
            } catch (Exception e) { DetectiveMod.LOGGER.debug("Аудио шёпота призрака недоступно: {}", e.toString()); }
        });
    }

    private void playDirect(ServerPlayer target, short[] pcm) {
        try {
            var voicePlayer = voice.getPlayerManager().getPlayerByInstance(target);
            if (voicePlayer == null) return;
            ServerDirectSource source = line.createDirectSource(voicePlayer, false);
            ArrayAudioFrameProvider provider = new ArrayAudioFrameProvider(voice, false);
            provider.addSamples(pcm); provider.addEnd();
            AudioSender sender = source.createAudioSender(provider);
            sender.onStop(() -> { source.remove(); provider.close(); }); sender.start();
        } catch (Exception e) { DetectiveMod.LOGGER.debug("Прямой источник шёпота недоступен: {}", e.toString()); }
    }

    public boolean isSpeaking(java.util.UUID entityId) {
        return entityId != null && active.containsKey(entityId);
    }

    /**
     * Синтез всего ответа одной фразой, чтобы границы предложений не создавали
     * отдельные генерации TTS и швы воспроизведения.
     */
    public void speakSentences(NpcHumanEntity npc, java.util.List<String> texts, String speaker,
                               java.util.List<String> emotions, java.util.Collection<ServerPlayer> listeners) {
        speakSentences(npc, texts, speaker, emotions, listeners, () -> {}, () -> {});
    }

    public void speakSentences(NpcHumanEntity npc, java.util.List<String> texts, String speaker,
                               java.util.List<String> emotions, java.util.Collection<ServerPlayer> listeners,
                               Runnable onPlaybackStart, Runnable onPlaybackEnd) {
        if (npc == null || !npc.isAlive() || texts == null || texts.isEmpty() || texts.size() > 3) {
            onPlaybackEnd.run();
            return;
        }
        String wholeText = String.join(" ", texts).strip();
        if (wholeText.isBlank() || wholeText.length() > 600) {
            onPlaybackEnd.run();
            return;
        }
        ttsWorker.submit(() -> {
            try {
                short[] pcm = synthesizeOne(wholeText, speaker,
                        emotions != null && !emotions.isEmpty() ? emotions.getFirst() : "neutral");
                // Сохранение исходной логики: тот же FIFO-воркер и тот же вызов playClip.
                if (pcm.length != 0) playClip(npc, pcm, listeners, onPlaybackStart, onPlaybackEnd);
                else onPlaybackEnd.run();
            } catch (Exception e) {
                onPlaybackEnd.run();
                DetectiveMod.LOGGER.debug("Воспроизведение TTS недоступно: {}", e.toString());
            }
        });
    }

    private short[] synthesizeOne(String text, String speaker, String emotion)
            throws IOException, InterruptedException {
        if (text == null || text.isBlank() || text.length() > 600) throw new IOException("Некорректный текст TTS");
        JsonObject request = new JsonObject(); request.addProperty("text", text);
        request.addProperty("speaker", speaker); request.addProperty("emotion", emotion);
        request.addProperty("voice_instruct", "");
        request.addProperty("request_id", java.util.UUID.randomUUID().toString().replace("-", ""));
        JsonObject response = postTts(request, Duration.ofSeconds(90));
        if (!response.has("audio_base64")) throw new IOException("TTS не вернул аудио");
        return decodeWav(Base64.getDecoder().decode(response.get("audio_base64").getAsString()));
    }

    private void playClip(NpcHumanEntity npc, short[] pcm, java.util.Collection<ServerPlayer> listeners,
                          Runnable onPlaybackStart, Runnable onPlaybackEnd) {
        server.execute(() -> {
            if (!npc.isAlive() || pcm.length == 0) {
                onPlaybackEnd.run();
                return;
            }
            try {
                ServerEntitySource source = createNpcSource(npc, listeners);
                ArrayAudioFrameProvider provider = new ArrayAudioFrameProvider(voice, false);
                provider.addSamples(pcm);
                AudioSender sender = source.createAudioSender(provider, (short) 24);
                active.put(npc.getUUID(), sender);
                // onStop может выстрелить из корутины раньше, чем вернётся sender.start().
                // Статус "думает.." снимается в любом случае, без гонки с флагом.
                sender.onStop(() -> { active.remove(npc.getUUID()); source.remove(); provider.close(); onPlaybackEnd.run(); });
                onPlaybackStart.run();
                sender.start();
            } catch (Exception e) {
                onPlaybackEnd.run();
                DetectiveMod.LOGGER.warn("Не удалось воспроизвести голос NPC: {}", e.toString());
            }
        });
    }

    private JsonObject postTts(JsonObject request, Duration timeout) throws IOException, InterruptedException {
        long started = System.nanoTime();
        long deadline = System.nanoTime() + TTS_BUSY_RETRY_WINDOW.toNanos();
        while (true) {
            try {
                JsonObject response = DetectiveMod.sidecar().post("/v1/tts", request, timeout);
                DetectiveMod.LOGGER.info("TTS завершён за {} мс ({} текстовых элементов)",
                        Duration.ofNanos(System.nanoTime() - started).toMillis(),
                        request.has("texts") ? request.getAsJsonArray("texts").size() : 1);
                return response;
            } catch (IOException e) {
                if (!isTtsBusy(e) || System.nanoTime() >= deadline) throw e;
                Thread.sleep(Math.min(TTS_BUSY_RETRY_DELAY_MS,
                        Math.max(1L, Duration.ofNanos(deadline - System.nanoTime()).toMillis())));
            }
        }
    }

    private static boolean isTtsBusy(IOException error) {
        String message = error.getMessage();
        if (message == null || !message.contains("HTTP 429")) return false;
        // Sidecar помечает {"error":{"code":"busy",...}} как единственный
        // повторяемый ответ TTS. Другие лимиты не скрываем.
        return message.contains("\"code\":\"busy\"")
                || message.contains("'code':'busy'")
                || message.contains("tts is busy")
                || message.contains("tts is busy with another inference request");
    }

    /**
     * Голосовой источник NPC без world-иконки: иконка микрофона Plasmo Voice
     * должна оставаться только у игроков, а над NPC показывается текстовый статус.
     */
    private ServerEntitySource createNpcSource(NpcHumanEntity npc, java.util.Collection<ServerPlayer> listeners) {
        ModServerEntity<Entity> adapter = new ModServerEntity<>(voice.getMinecraftServer(), npc);
        ServerEntitySource source = line.createEntitySource(adapter, false, new OpusDecoderInfo(),
                created -> created.setIconVisible(false));
        source.clearFilters();
        source.addFilter(player -> listeners.stream().anyMatch(p -> p.getUUID().equals(player.getInstance().getUuid())));
        return source;
    }

    private static short[] decodeWav(byte[] wav) throws IOException {
        if (wav.length < 44 || wav.length > 12 * 1024 * 1024) throw new IOException("Некорректный размер TTS WAV");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(wav));
        byte[] riff = in.readNBytes(4); int fileSize = Integer.reverseBytes(in.readInt()); byte[] wave = in.readNBytes(4);
        if (!java.util.Arrays.equals(riff, new byte[]{'R','I','F','F'}) || !java.util.Arrays.equals(wave, new byte[]{'W','A','V','E'})) throw new IOException("не RIFF/WAVE");
        int channels = 0, rate = 0, bits = 0, dataSize = -1; byte[] data = null;
        while (in.available() >= 8) {
            String id = new String(in.readNBytes(4), java.nio.charset.StandardCharsets.US_ASCII);
            int size = Integer.reverseBytes(in.readInt()); if (size < 0 || size > in.available()) throw new IOException("Некорректный чанк WAV");
            byte[] chunk = in.readNBytes(size);
            if (id.equals("fmt ") && size >= 16) {
                int format = Short.toUnsignedInt(java.nio.ByteBuffer.wrap(chunk).order(java.nio.ByteOrder.LITTLE_ENDIAN).getShort(0));
                channels = Short.toUnsignedInt(java.nio.ByteBuffer.wrap(chunk).order(java.nio.ByteOrder.LITTLE_ENDIAN).getShort(2));
                rate = java.nio.ByteBuffer.wrap(chunk).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(4);
                bits = Short.toUnsignedInt(java.nio.ByteBuffer.wrap(chunk).order(java.nio.ByteOrder.LITTLE_ENDIAN).getShort(14));
                if (format != 1) throw new IOException("TTS должен быть PCM");
            } else if (id.equals("data")) { data = chunk; dataSize = size; break; }
        }
        if (channels != 1 || rate != 48000 || bits != 16 || data == null || data.length % 2 != 0) throw new IOException("TTS должен быть PCM16 моно 48к WAV");
        short[] out = new short[data.length / 2];
        for (int i = 0; i < out.length; i++) out[i] = (short) ((data[i * 2] & 0xff) | (data[i * 2 + 1] << 8));
        return out;
    }

    @Override public void close() { active.values().forEach(AudioSender::stop); active.clear(); ttsWorker.shutdownNow(); if (line != null) voice.getSourceLineManager().unregister(line.getId()); }
}
