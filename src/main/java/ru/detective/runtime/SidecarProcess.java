package ru.detective.runtime;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import ru.detective.DetectiveMod;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Владеет опциональным локальным ML-sidecar. Слушает и подключается только к loopback. */
public final class SidecarProcess implements AutoCloseable {
    private static final int MAX_RESPONSE = 6 * 1024 * 1024;
    private static final Gson GSON = new Gson();
    private final ExecutorService io = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "detective-sidecar-io"); t.setDaemon(true); return t;
    });
    private final ExecutorService httpIo = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "detective-sidecar-http"); t.setDaemon(true); return t;
    });
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .executor(httpIo).followRedirects(HttpClient.Redirect.NEVER).build();
    private final AtomicBoolean closed = new AtomicBoolean();
    private Process process;
    private URI base;
    private String token;
    private volatile boolean ready;

    public static boolean isConfigured() {
        Path root = FabricLoader.getInstance().getGameDir().resolve("detective/runtime");
        return Files.isRegularFile(root.resolve("sidecar/launch.py"))
                && Files.isRegularFile(root.resolve("models/QVikhr-3-4B-Instruction-Q4_K_M.gguf"))
                && Files.isRegularFile(root.resolve("bin/llama-server.exe"));
    }

    public void start() {
        if (!isConfigured()) {
            DetectiveMod.LOGGER.info("Локальный ML runtime не настроен: разместите sidecar, модели и llama-server в detective/runtime");
            return;
        }
        io.submit(this::startInternal);
    }

    private void startInternal() {
        try {
            if (closed.get()) return;
            Path root = FabricLoader.getInstance().getGameDir().resolve("detective/runtime").toAbsolutePath().normalize();
            Path launcher = root.resolve("sidecar/launch.py");
            Path python = Path.of(System.getProperty("detective.python", "python"));
            Path models = root.resolve("models");
            Path llama = root.resolve("bin/llama-server.exe");
            byte[] secret = new byte[48]; new SecureRandom().nextBytes(secret);
            token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
            ProcessBuilder builder = new ProcessBuilder(python.toString(), "-I", launcher.toString(),
                    "--models-root", models.toString(), "--llama-server", llama.toString(),
                    "--parent-pid", Long.toString(ProcessHandle.current().pid()), "--profile", "auto");
            builder.directory(root.toFile());
            builder.environment().put("DETECTIVE_SIDECAR_TOKEN", token);
            builder.redirectError(ProcessBuilder.Redirect.appendTo(root.resolve("sidecar.log").toFile()));
            process = builder.start();
            if (closed.get()) { process.destroyForcibly(); return; }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                process.getOutputStream().close();
                String line = reader.readLine();
                if (line == null || line.length() > 4096) throw new IOException("sidecar не объявил свой endpoint");
                JsonObject announce = JsonParser.parseString(line).getAsJsonObject();
                if (!"listening".equals(announce.get("event").getAsString()) || announce.get("protocol").getAsInt() != 1
                        || !"127.0.0.1".equals(announce.get("host").getAsString()))
                    throw new IOException("некорректное или non-loopback объявление sidecar");
                int port = announce.get("port").getAsInt();
                if (port < 1 || port > 65535) throw new IOException("некорректный порт sidecar");
                base = URI.create("http://127.0.0.1:" + port);
            }
            pollHealth();
            io.submit(this::heartbeatLoop);
            DetectiveMod.LOGGER.info("Локальный sidecar поднят: {}", base);
        } catch (Exception e) {
            DetectiveMod.LOGGER.warn("Не удалось запустить локальный sidecar; включается текстовый режим: {}", e.toString());
            close();
        }
    }

    private void pollHealth() throws Exception {
        long deadline = System.nanoTime() + Duration.ofMinutes(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (closed.get()) throw new IOException("запуск sidecar отменён");
            if (process == null || !process.isAlive()) throw new IOException("процесс sidecar завершился");
            try {
                JsonObject health = request("GET", "/health", null, Duration.ofSeconds(20));
                String phase = health.has("state") ? health.get("state").getAsString() : "unknown";
                // Раньше 'degraded' считался готовностью: TTS мог быть недоступен, но мод
                //продолжал слать реплики без озвучки и только DEBUG-логи. Требуем полной
                //готовности — иначе честно уходим в текстовый режим с видимым предупреждением.
                ready = "ready".equals(phase);
                if (ready) {
                    DetectiveMod.LOGGER.info("ML sidecar status={}; capabilities={}", phase,
                            health.has("capabilities") ? health.get("capabilities") : "{}");
                    return;
                }
                if ("degraded".equals(phase)) {
                    DetectiveMod.LOGGER.warn("ML sidecar degraded (часть моделей недоступна): {}", health);
                }
                if ("error".equals(phase)) throw new IOException("ошибка запуска sidecar: " + health);
            } catch (IOException ignored) {
                // Во время загрузки модели llama-server может принять соединение, но отвечать
                // медленно или отказать; в обоих случаях продолжаем опрос до дедлайна.
            } catch (InterruptedException e) {
                throw e;
            }
            Thread.sleep(1000);
        }
        throw new IOException("загрузка моделей sidecar не уложилась в 10 минут");
    }

    private void heartbeatLoop() {
        int failures = 0;
        while (!closed.get() && !Thread.currentThread().isInterrupted() && process != null && process.isAlive()) {
            try {
                request("POST", "/v1/heartbeat", Map.of(), Duration.ofSeconds(5));
                failures = 0;
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                failures++;
                if (failures >= 3) {
                    ready = false;
                    DetectiveMod.LOGGER.warn("Потеряна связь с локальным sidecar: {}", e.toString());
                    return;
                }
                DetectiveMod.LOGGER.debug("Sidecar heartbeat retry {} (sidecar busy?): {}", failures, e.toString());
            }
        }
    }

    public JsonObject get(String path, Duration timeout) throws IOException, InterruptedException {
        if (!ready) throw new IOException("локальный ML недоступен");
        return request("GET", path, null, timeout);
    }

    public JsonObject post(String path, JsonObject body, Duration timeout) throws IOException, InterruptedException {
        if (!ready) throw new IOException("локальный ML недоступен");
        return request("POST", path, body, timeout);
    }

    private JsonObject request(String method, String path, Object body, Duration timeout) throws IOException, InterruptedException {
        if (base == null || token == null) throw new IOException("sidecar не запущен");
        HttpRequest.Builder b = HttpRequest.newBuilder(base.resolve(path)).timeout(timeout)
                .header("Authorization", "Bearer " + token).header("Accept", "application/json");
        if ("POST".equals(method)) b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(
                body == null ? "{}" : GSON.toJson(body), StandardCharsets.UTF_8));
        else b.GET();
        HttpResponse<InputStream> response = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
        int status = response.statusCode();
        byte[] bytes;
        try (InputStream input = response.body(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) != -1) {
                if (output.size() + read > MAX_RESPONSE) throw new IOException("ответ sidecar превышает лимит");
                output.write(chunk, 0, read);
            }
            bytes = output.toByteArray();
        }
        if (status < 200 || status >= 300)
            throw new IOException("sidecar HTTP " + status + ": " + new String(bytes, StandardCharsets.UTF_8));
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    public boolean ready() { return ready; }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        ready = false;
        if (process != null && process.isAlive()) {
            try { request("POST", "/v1/shutdown", Map.of(), Duration.ofSeconds(2)); }
            catch (Exception ignored) { }
            try { if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroy();
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); process.destroyForcibly(); }
        }
        process = null; base = null; token = null; io.shutdownNow(); httpIo.shutdownNow();
    }
}
