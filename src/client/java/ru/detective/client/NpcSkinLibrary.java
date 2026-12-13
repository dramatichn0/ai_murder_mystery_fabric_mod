package ru.detective.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.fabricmc.loader.api.FabricLoader;
import ru.detective.DetectiveMod;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Загружает скины NPC из папки 64x64 со слоями скина игрока.
 * Каталоги поиска (по порядку): <game dir>/detective_skins, <working dir>/detective_skins.
 * Скин <profileId>.png (например npc_maria.png) привязывается к этому профилю NPC;
 * если для профиля нет своего файла, берётся первый найденный скин.
 * Папка периодически пересканируется, новые файлы подхватываются без перезапуска.
 */
public final class NpcSkinLibrary {
    private static final long SCAN_INTERVAL_MS = 3000;
    private static final Map<String, Identifier> BY_FILE = new HashMap<>();
    private static final Map<String, Identifier> BY_PROFILE = new HashMap<>();
    private static List<String> folderSignature = List.of();
    private static long lastScanMs;
    private static boolean scanned;

    private record Entry(String fileName, long lastModified, long size, Path source) {}

    private NpcSkinLibrary() {}

    private static List<Path> searchDirs() {
        List<Path> dirs = new ArrayList<>();
        dirs.add(FabricLoader.getInstance().getGameDir().resolve("detective_skins"));
        dirs.add(Path.of("").toAbsolutePath().resolve("detective_skins"));
        return dirs;
    }

    public static Identifier textureFor(String profileId) {
        scanIfNeeded();
        if (profileId != null && !profileId.isBlank()) {
            Identifier dedicated = BY_PROFILE.get(profileId.toLowerCase());
            if (dedicated != null) return dedicated;
        }
        Identifier first = BY_FILE.values().stream().findFirst().orElse(null);
        if (first != null) return first;
        return defaultSkin();
    }

    private static void scanIfNeeded() {
        long now = System.currentTimeMillis();
        if (scanned && now - lastScanMs < SCAN_INTERVAL_MS) return;
        lastScanMs = now;
        scanned = true;
        List<Entry> entries = new ArrayList<>();
        Path usedDir = null;
        for (Path dir : searchDirs()) {
            List<Entry> found = listEntries(dir);
            if (!found.isEmpty()) { entries = found; usedDir = dir; break; }
        }
        if (usedDir == null) usedDir = searchDirs().getFirst();
        List<String> signature = entries.stream().map(e -> e.fileName + ":" + e.lastModified + ":" + e.size).toList();
        if (signature.equals(folderSignature)) return;
        folderSignature = signature;
        BY_FILE.clear();
        BY_PROFILE.clear();
        int loaded = 0;
        for (Entry entry : entries) {
            Identifier id = register(entry);
            if (id == null) continue;
            loaded++;
            BY_FILE.put(entry.fileName().toLowerCase(), id);
            String profileKey = entry.fileName();
            int dot = profileKey.lastIndexOf('.');
            if (dot > 0) profileKey = profileKey.substring(0, dot);
            BY_PROFILE.putIfAbsent(profileKey.toLowerCase(), id);
        }
        DetectiveMod.LOGGER.info("Скины NPC: загружено {} из {} в {} ({})", loaded, entries.size(), usedDir,
                loaded == 0 ? "нет рабочих PNG" : "ok");
    }

    private static List<Entry> listEntries(Path dir) {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".png"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase()))
                    .map(p -> {
                        try {
                            return new Entry(p.getFileName().toString(),
                                    Files.getLastModifiedTime(p).toMillis(), Files.size(p), p);
                        } catch (IOException e) { return null; }
                    })
                    .filter(e -> e != null)
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static Identifier register(Entry entry) {
        try (InputStream in = Files.newInputStream(entry.source())) {
            NativeImage image = NativeImage.read(in);
            Identifier id = DetectiveMod.id("skin/" + entry.fileName().toLowerCase());
            Minecraft.getInstance().getTextureManager().register(id,
                    new DynamicTexture(() -> "Detective NPC skin " + entry.fileName(), image));
            return id;
        } catch (IOException | RuntimeException e) {
            DetectiveMod.LOGGER.warn("Не удалось загрузить скин {}: {}", entry.fileName(), e.toString());
            return null;
        }
    }

    private static Identifier defaultSkin() {
        try (InputStream in = NpcSkinLibrary.class.getResourceAsStream("/assets/detective/textures/entity/npc_default.png")) {
            if (in == null) {
                NativeImage blank = new NativeImage(64, 64, true);
                for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) blank.setPixelABGR(x, y, 0xFF707070);
                Identifier id = DetectiveMod.id("skin/fallback");
                Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "Detective NPC fallback skin", blank));
                return id;
            }
            NativeImage image = NativeImage.read(in);
            Identifier id = DetectiveMod.id("skin/fallback");
            Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "Detective NPC fallback skin", image));
            return id;
        } catch (IOException | RuntimeException e) {
            return Identifier.withDefaultNamespace("textures/misc/white.png");
        }
    }
}
