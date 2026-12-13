package ru.detective.core.npc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class NpcProfiles {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final List<NpcProfile> DEFAULTS = List.of(
            new NpcProfile("npc_1", "Анна Миронова", "Архивистка. Говорит осторожно и точно.", "serena", Map.of("npc_2", 30, "npc_3", 65, "npc_5", -25, "npc_7", 45)),
            new NpcProfile("npc_2", "Борис Лавров", "Механик. Ворчливый, наблюдательный.", "ryan", Map.of("npc_1", 30, "npc_4", -70, "npc_6", 55, "npc_8", -35)),
            new NpcProfile("npc_3", "Вера Соколова", "Врач. Спокойная, внимательная к самочувствию людей.", "vivian", Map.of("npc_1", 65, "npc_5", 50, "npc_6", -20, "npc_8", 40)),
            new NpcProfile("npc_4", "Григорий Волков", "Ночной сторож. Немногословный, хорошо знает дом.", "uncle_fu", Map.of("npc_2", -70, "npc_5", 35, "npc_7", -45, "npc_8", 55)),
            new NpcProfile("npc_5", "Дарья Белова", "Журналистка. Энергичная, любознательная.", "ono_anna", Map.of("npc_1", -25, "npc_3", 50, "npc_4", 35, "npc_7", -60)),
            new NpcProfile("npc_6", "Егор Климов", "Садовник. Молчаливый, знает территорию.", "dylan", Map.of("npc_2", 55, "npc_3", -20, "npc_7", 30, "npc_8", 70)),
            new NpcProfile("npc_7", "Жанна Орлова", "Повар. Уверенная, помнит гостей кухни.", "sohee", Map.of("npc_1", 45, "npc_4", -45, "npc_5", -60, "npc_6", 30)),
            new NpcProfile("npc_8", "Захар Мельник", "Курьер. Тревожный, иногда путает время.", "aiden", Map.of("npc_2", -35, "npc_3", 40, "npc_4", 55, "npc_6", 70)));

    private NpcProfiles() {}

    public static List<NpcProfile> loadOrCreate() {
        Path path = FabricLoader.getInstance().getGameDir().resolve("detective/config/npcs.json");
        try {
            if (!Files.exists(path)) {
                Files.createDirectories(path.toAbsolutePath().getParent());
                Files.writeString(path, JSON.toJson(DEFAULTS) + "\n", StandardCharsets.UTF_8);
                return DEFAULTS;
            }
            NpcProfile[] loaded = JSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), NpcProfile[].class);
            if (loaded == null || loaded.length < 1 || loaded.length > 32) throw new IllegalArgumentException("Ожидался список из 1..32 NPC");
            List<NpcProfile> profiles = List.of(loaded);
            if (profiles.stream().map(NpcProfile::id).distinct().count() != profiles.size()) throw new IllegalArgumentException("ID NPC повторяются");
            return profiles;
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Не удалось загрузить профили NPC из " + path + ": " + e.getMessage(), e);
        }
    }
}
