package ru.detective.core.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import ru.detective.core.game.GameRules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Некорректная пользовательская конфигурация сохраняется и сообщается, а не молча перезаписывается. */
public record DetectiveConfig(int investigationSeconds, int huntSeconds, int accusationTimeoutSeconds,
                              int punishmentSeconds, int mistakesAllowed, int huntBudget, int killerWinThreshold, int npcCount,
                              boolean debug, boolean transcriptionActionbar, int ghostWhisperUses) {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    public static final DetectiveConfig DEFAULT = new DetectiveConfig(
            60, 60, 40, 20, 1, 1, 3, 8, false, true, 1);

    /** Gson подставляет 0/false/null в отсутствующие поля записи, что ломает валидацию.
     *  Подставляем дефолты до десериализации, чтобы старые конфиги грузились без правки вручную. */
    private static final com.google.gson.JsonObject DEFAULT_JSON =
            JSON.toJsonTree(DEFAULT).getAsJsonObject();

    public DetectiveConfig {
        new GameRules(investigationSeconds, huntSeconds, accusationTimeoutSeconds, punishmentSeconds,
                mistakesAllowed, huntBudget, killerWinThreshold, npcCount);
        if (ghostWhisperUses < 0)
            throw new IllegalArgumentException("Недопустимое число шёпотов призрака");
    }

    public GameRules rules() {
        return new GameRules(investigationSeconds, huntSeconds, accusationTimeoutSeconds, punishmentSeconds,
                mistakesAllowed, huntBudget, killerWinThreshold, npcCount);
    }

    public static Path path() {
        return FabricLoader.getInstance().getGameDir().resolve("detective/config/game.json");
    }

    public static DetectiveConfig loadOrCreate() {
        return loadOrCreate(path());
    }

    public static DetectiveConfig loadOrCreate(Path path) {
        try {
            if (!Files.exists(path)) {
                Files.createDirectories(path.toAbsolutePath().getParent());
                Files.writeString(path, JSON.toJson(DEFAULT) + "\n", StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE_NEW);
                return DEFAULT;
            }
            com.google.gson.JsonObject json = com.google.gson.JsonParser.parseString(
                    Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            for (java.util.Map.Entry<String, com.google.gson.JsonElement> entry : DEFAULT_JSON.entrySet())
                if (!json.has(entry.getKey())) json.add(entry.getKey(), entry.getValue());
            DetectiveConfig config = JSON.fromJson(json, DetectiveConfig.class);
            if (config == null) throw new IllegalArgumentException("Пустой конфиг");
            return config;
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Не удалось загрузить " + path + ": " + failure.getMessage(), failure);
        }
    }
}
