package ru.detective.runtime;

import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import su.plo.voice.api.addon.AddonInitializer;
import su.plo.voice.api.addon.InjectPlasmoVoice;
import su.plo.voice.api.addon.annotation.Addon;
import su.plo.voice.api.audio.codec.AudioDecoder;
import su.plo.voice.api.event.EventPriority;
import su.plo.voice.api.event.EventSubscribe;
import su.plo.voice.api.server.PlasmoVoiceServer;
import su.plo.voice.api.server.event.audio.source.PlayerSpeakEvent;
import su.plo.voice.api.server.event.audio.source.PlayerSpeakEndEvent;
import su.plo.voice.proto.packets.udp.serverbound.PlayerAudioPacket;
import ru.detective.DetectiveMod;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Серверный addon Plasmo Voice. У каждого игрока своё независимое stateful-состояние Opus-декодера. */
@Addon(id = "detective_voice", name = "Детектив", version = "0.1.0", authors = {"Detective Team"})
public final class DetectiveVoiceAddon implements AddonInitializer, AutoCloseable {
    private static final int MAX_PCM_BYTES = 48000 * 2 * 45;
    // Пауза, после которой фраза считается завершённой. 800мс достаточно, чтобы не
    // разбивать живую речь, но убирает лишнюю секунду ожидания перед STT по сравнению
    // с прежними 1600мс.
    private static final long MAX_GAP_MS = 800;
    private final Map<UUID, Stream> streams = new ConcurrentHashMap<>();
    private final ExecutorService sttWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "detective-voice-stt"); t.setDaemon(true); return t;
    });
    private volatile PlasmoVoiceServer voice;
    @InjectPlasmoVoice
    private PlasmoVoiceServer injectedVoice;
    private volatile MinecraftServer server;
    private volatile boolean closed;

    @Override public void onAddonInitialize() {
        try {
            voice = injectedVoice;
            if (voice == null) throw new IllegalStateException("Инъекция Plasmo Voice не выполнена");
            if (server != null) voice.getEventBus().register(this, this);
            if (server != null) DetectiveMod.onVoiceReady(voice, server);
            DetectiveMod.setVoiceReady(true);
            DetectiveMod.LOGGER.info("Зарегистрирован Plasmo Voice addon Detective");
        } catch (Throwable failure) {
            DetectiveMod.setVoiceReady(false);
            DetectiveMod.LOGGER.error("Не удалось инициализировать Plasmo Voice addon", failure);
        }
    }

    public void bind(MinecraftServer minecraftServer) {
        this.server = minecraftServer;
        if (voice != null) {
            voice.getEventBus().register(this, this);
            DetectiveMod.onVoiceReady(voice, minecraftServer);
        }
        DetectiveMod.setVoiceReady(voice != null);
    }

    @EventSubscribe(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPlayerSpeak(PlayerSpeakEvent event) {
        // UDP-события приходят в потоке Netty; игровое состояние живёт только в серверном потоке.
        // Здесь снимаем только данные пакета и переходим в серверный поток, как и transcribe().
        MinecraftServer current = server;
        if (closed || voice == null || current == null || DetectiveMod.game() == null) return;
        UUID playerId = event.getPlayer().getInstance().getUuid();
        PlayerAudioPacket packet = event.getPacket();
        current.execute(() -> handleSpeech(current, playerId, packet));
    }

    private void handleSpeech(MinecraftServer current, UUID playerId, PlayerAudioPacket packet) {
        if (closed || DetectiveMod.game() == null) return;
        if (DetectiveMod.game().snapshot().phase() != ru.detective.core.game.GamePhase.INVESTIGATION) return;
        ServerPlayer player = current.getPlayerList().getPlayer(playerId);
        if (player == null || !DetectiveMod.game().isLivingInvestigator(playerId)) return;
        try {
            Stream stream = streams.computeIfAbsent(playerId, ignored -> open(packet.isStereo()));
            if (stream.stereo != packet.isStereo()) { closeStream(playerId); return; }
            long now = System.currentTimeMillis();
            if (stream.lastMs != 0 && now - stream.lastMs > MAX_GAP_MS && stream.pcm.size() > 0) flush(playerId, stream);
            byte[] opus = voice.getDefaultEncryption().decrypt(packet.getData());
            short[] pcm = stream.decoder.decode(opus);
            if (pcm.length == 0) return;
            int samples = stream.stereo ? pcm.length / 2 : pcm.length;
            int bytes = samples * 2;
            if (stream.pcm.size() + bytes > MAX_PCM_BYTES) { flush(playerId, stream); return; }
            if (stream.stereo) {
                for (int i = 0; i + 1 < pcm.length; i += 2) {
                    short mono = (short) (((int) pcm[i] + pcm[i + 1]) / 2);
                    stream.pcm.write(mono & 0xff); stream.pcm.write((mono >>> 8) & 0xff);
                }
            } else {
                for (short sample : pcm) { stream.pcm.write(sample & 0xff); stream.pcm.write((sample >>> 8) & 0xff); }
            }
            stream.lastMs = now;
        } catch (Exception error) {
            DetectiveMod.LOGGER.debug("Ошибка decode Plasmo voice frame: {}", error.toString());
            closeStream(playerId);
        }
    }

    @EventSubscribe(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPlayerSpeakEnd(PlayerSpeakEndEvent event) {
        MinecraftServer current = server;
        if (closed || current == null || DetectiveMod.game() == null) return;
        UUID playerId = event.getPlayer().getInstance().getUuid();
        current.execute(() -> handleSpeakEnd(playerId));
    }

    private void handleSpeakEnd(UUID playerId) {
        if (closed || DetectiveMod.game() == null) return;
        if (!DetectiveMod.game().isLivingInvestigator(playerId)) return;
        Stream stream = streams.remove(playerId);
        if (stream == null) return;
        try { flush(playerId, stream); }
        finally { stream.decoder.close(); }
    }

    private Stream open(boolean stereo) {
        AudioDecoder decoder = voice.createOpusDecoder(stereo);
        try { decoder.open(); }
        catch (Exception failure) { decoder.close(); throw new IllegalStateException("Декодер Opus недоступен", failure); }
        return new Stream(decoder, stereo);
    }

    private void flush(UUID playerId, Stream stream) {
        byte[] pcm = stream.pcm.toByteArray();
        stream.pcm.reset();
        if (pcm.length < 4800) return;
        byte[] wav = pcmWav(pcm, 48000, 1);
        sttWorker.submit(() -> transcribe(playerId, wav));
    }

    private void transcribe(UUID playerId, byte[] wav) {
        try {
            if (closed || DetectiveMod.sidecar() == null || !DetectiveMod.sidecar().ready()) return;
            JsonObject request = new JsonObject();
            request.addProperty("audio_base64", java.util.Base64.getEncoder().encodeToString(wav));
            request.addProperty("request_id", UUID.randomUUID().toString().replace("-", ""));
            JsonObject result = DetectiveMod.sidecar().post("/v1/stt", request, Duration.ofSeconds(50));
            String text = result.has("text") ? result.get("text").getAsString().strip() : "";
            if (text.isEmpty() || text.length() > 4000) return;
            MinecraftServer current = server;
            if (current == null) return;
            current.execute(() -> {
                if (DetectiveMod.game() == null || !DetectiveMod.game().isLivingInvestigator(playerId)) return;
                ServerPlayer player = current.getPlayerList().getPlayer(playerId);
                if (player == null) return;
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Речь распознана] " + text));
                DetectiveMod.handleVoiceTranscript(current, player, text);
            });
        } catch (Exception e) {
            DetectiveMod.LOGGER.debug("STT недоступен: {}", e.toString());
        }
    }

    private void closeStream(UUID playerId) {
        Stream stream = streams.remove(playerId);
        if (stream != null) stream.decoder.close();
    }

    @Override public void close() {
        closed = true;
        if (voice != null) voice.getEventBus().unregister(this);
        streams.keySet().forEach(this::closeStream);
        sttWorker.shutdownNow();
        DetectiveMod.setVoiceReady(false);
    }

    private static byte[] pcmWav(byte[] pcm, int sampleRate, int channels) {
        int data = pcm.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(data + 44);
        writeAscii(out, "RIFF"); writeInt(out, data + 36); writeAscii(out, "WAVE");
        writeAscii(out, "fmt "); writeInt(out, 16); writeShort(out, 1); writeShort(out, channels);
        writeInt(out, sampleRate); writeInt(out, sampleRate * channels * 2); writeShort(out, channels * 2); writeShort(out, 16);
        writeAscii(out, "data"); writeInt(out, data); out.writeBytes(pcm);
        return out.toByteArray();
    }
    private static void writeAscii(ByteArrayOutputStream out, String value) { out.writeBytes(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
    private static void writeInt(ByteArrayOutputStream out, int value) { out.write(value); out.write(value >>> 8); out.write(value >>> 16); out.write(value >>> 24); }
    private static void writeShort(ByteArrayOutputStream out, int value) { out.write(value); out.write(value >>> 8); }

    private static final class Stream {
        final AudioDecoder decoder; final boolean stereo; final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        volatile long lastMs;
        Stream(AudioDecoder decoder, boolean stereo) { this.decoder = decoder; this.stereo = stereo; }
    }
}
