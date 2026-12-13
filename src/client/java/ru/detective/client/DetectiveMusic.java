package ru.detective.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.SoundSource;
import ru.detective.DetectiveSounds;

/**
 * Клиентский фон по фазам: мирный трек на расследовании/сборе, охотничий на охоте.
 * Подменяет ванильную музыку через MusicManager, чтобы дорожки не накладывались друг на друга.
 * Громкость дорожек задаётся их собственными SoundEvent и настройками звука Minecraft.
 */
public final class DetectiveMusic {
    enum Track { NONE, HUNT, UNPLEASING }

    private static Track current = Track.NONE;

    private DetectiveMusic() { }

    /** Вызывать каждый клиентский тик; реагирует только на смену категории фазы. */
    static void update() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            stop();
            current = Track.NONE;
            return;
        }
        var phase = DetectiveClientState.phase();
        Track desired = map(phase == null ? "" : phase.phase());
        if (desired == current) {
            // MusicManager мог остановить наш трек (смена биома/меню/пауза) — подстраховываем.
            if (desired != Track.NONE && !hasOurMusic(client, desired)) play(client, desired);
            return;
        }

        boolean peacefulToHunt = current == Track.UNPLEASING && desired == Track.HUNT;
        stop();
        if (peacefulToHunt) playThunder(client);
        current = desired;
        if (desired != Track.NONE) play(client, desired);
    }

    /** Полностью снимает наш фон (при выходе из мира/отключении). */
    static void stop() {
        try {
            Minecraft.getInstance().getMusicManager().stopPlaying();
        } catch (Throwable ignored) {
            // Звуковое устройство может быть недоступно — не роняем клиент.
        }
    }

    static void clear() {
        stop();
        current = Track.NONE;
    }

    /** Чистое маппирование фазы в категорию трека (без Minecraft-зависимостей). */
    static Track map(String phase) {
        if (phase == null) return Track.NONE;
        return switch (phase) {
            case "hunt" -> Track.HUNT;
            case "investigation", "meeting", "accusation" -> Track.UNPLEASING;
            default -> Track.NONE;
        };
    }

    /**
     * Подменяем ванильную музыку через MusicManager.startPlaying(): он сам остановит
     * предыдущий трек и не подсунет биомную музыку, пока играет наш SoundEvent.
     */
    private static void play(Minecraft client, Track track) {
        try {
            var holder = BuiltInRegistries.SOUND_EVENT.get(idFor(track)).orElse(null);
            if (holder == null) return;
            client.getMusicManager().startPlaying(new Music(holder, 0, 0, true));
        } catch (Throwable ignored) {
            // Звук — не критичная подсистема.
        }
    }

    private static Identifier idFor(Track track) {
        return track == Track.HUNT
                ? DetectiveSounds.MUSIC_HUNT.location()
                : DetectiveSounds.MUSIC_UNPLEASING.location();
    }

    private static boolean hasOurMusic(Minecraft client, Track track) {
        try {
            var holder = BuiltInRegistries.SOUND_EVENT.get(idFor(track)).orElse(null);
            if (holder == null) return false;
            return client.getMusicManager().isPlayingMusic(new Music(holder, 0, 0, true));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Звук перехода мир→охота из mp3 (сбалансирован по громкости с дорожками). */
    private static void playThunder(Minecraft client) {
        try {
            if (client.level != null && client.player != null)
                client.level.playLocalSound(client.player.blockPosition(),
                        DetectiveSounds.MUSIC_TRANSITION, SoundSource.MASTER,
                        1.0F, 1.0F, false);
        } catch (Throwable ignored) {
            // Не роняем клиент, если звук недоступен.
        }
    }
}
