package ru.detective;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvent;

/** Звуковые события мода: фон охоты и фоновое расследование. */
public final class DetectiveSounds {
    private DetectiveSounds() { }

    public static final SoundEvent MUSIC_HUNT = Registry.register(
            BuiltInRegistries.SOUND_EVENT,
            DetectiveMod.id("music.hunt"),
            SoundEvent.createVariableRangeEvent(DetectiveMod.id("music.hunt")));

    public static final SoundEvent MUSIC_UNPLEASING = Registry.register(
            BuiltInRegistries.SOUND_EVENT,
            DetectiveMod.id("music.unpleasing"),
            SoundEvent.createVariableRangeEvent(DetectiveMod.id("music.unpleasing")));

    /** Звук перехода мир→охота: конвертированный из mp3 гром между двумя дорожками. */
    public static final SoundEvent MUSIC_TRANSITION = Registry.register(
            BuiltInRegistries.SOUND_EVENT,
            DetectiveMod.id("music.transition"),
            SoundEvent.createVariableRangeEvent(DetectiveMod.id("music.transition")));

    public static void register() {
        DetectiveMod.LOGGER.info("Зарегистрированы звуки: {}, {}, {}",
                BuiltInRegistries.SOUND_EVENT.getKey(MUSIC_HUNT),
                BuiltInRegistries.SOUND_EVENT.getKey(MUSIC_UNPLEASING),
                BuiltInRegistries.SOUND_EVENT.getKey(MUSIC_TRANSITION));
    }
}
