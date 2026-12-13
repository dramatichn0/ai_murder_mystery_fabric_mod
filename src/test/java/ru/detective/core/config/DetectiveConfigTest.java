package ru.detective.core.config;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DetectiveConfigTest {
    @TempDir
    Path tempDir;

    @Test
    void missingFieldsFallBackToDefaults() throws Exception {
        // Конфиг образца 26.1: без punishmentSeconds.
        // Gson подставил бы 0, что ломало валидацию GameRules и запуск клиента.
        String legacy = JsonParser.parseString(
                        Files.readString(Path.of("run", "client", "detective", "config", "game.json"),
                                StandardCharsets.UTF_8))
                .getAsJsonObject().toString();
        com.google.gson.JsonObject json = JsonParser.parseString(legacy).getAsJsonObject();
        json.remove("punishmentSeconds");

        Path path = tempDir.resolve("game.json");
        Files.writeString(path, json.toString(), StandardCharsets.UTF_8);

        DetectiveConfig config = DetectiveConfig.loadOrCreate(path);
        assertEquals(DetectiveConfig.DEFAULT.punishmentSeconds(), config.punishmentSeconds());
        assertEquals(60, config.investigationSeconds());
        assertEquals(60, config.huntSeconds());
    }

    @Test
    void invalidExplicitValueStillRejected() throws Exception {
        com.google.gson.JsonObject json = JsonParser.parseString(
                        Files.readString(Path.of("run", "client", "detective", "config", "game.json"),
                                StandardCharsets.UTF_8))
                .getAsJsonObject();
        json.addProperty("punishmentSeconds", 0);

        Path path = tempDir.resolve("game.json");
        Files.writeString(path, json.toString(), StandardCharsets.UTF_8);

        assertThrows(IllegalStateException.class, () -> DetectiveConfig.loadOrCreate(path));
    }
}
