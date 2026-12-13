package ru.detective.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Запечённая cell-карта особняка (ресурс: data/detective/mansion_grid.json).
 *
 * Зачем: раньше навигация держалась на «примерных» прямоугольниках MansionRoom
 * и хардкоде лестниц; отсюда off-by-1 и попытки пройти «через угол».
 * Здесь хранится реальная геометрия: по каждому блоку-поверхности известно,
 * где пол, проём или лестница.
 *
 * Соглашение координат: в JSON как в Minecraft — блок поверхности.
 * Моб стоит на блоке выше поверхности (feetY = surfaceY + 1) для surf/proem,
 * для stepping_stones лестниц блок под ногами совпадает с блоком в JSON.
 */
public final class MansionGrid {
    private MansionGrid() { }

    public enum Kind { SURF, PROEM, STAIR }

    /** Одна запечённая зона. rects — массив [x0, x1, z0, z1]. */
    public record Zone(String id, String name, Kind kind, int y,
                       int[][] rects, int[] shape, int[][] layers) { }

    /** Ключ ячейки сетки — блок поверхности (x, y, z). */
    public record Cell(int x, int y, int z) {
        public BlockPos toBlockPos() { return new BlockPos(x, y, z); }
    }

    private static final Map<String, Zone> ZONES = new HashMap<>();
    private static final Map<Cell, String> CELL_OWNER = new HashMap<>();
    private static final Set<Cell> WALKABLE = new HashSet<>();
    private static final Set<Cell> STAIRS = new HashSet<>();
    private static boolean loaded;

    static {
        load();
    }

    private static void load() {
        try (InputStream in = MansionGrid.class.getResourceAsStream("/data/detective/mansion_grid.json")) {
            if (in == null) {
                ru.detective.DetectiveMod.LOGGER.error("mansion_grid.json не найден — cell-навигация недоступна");
                loaded = false;
                return;
            }
            JsonObject root = JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray zones = root.getAsJsonArray("zones");
            for (JsonElement e : zones) {
                JsonObject z = e.getAsJsonObject();
                String id = z.get("id").getAsString();
                String name = z.has("name") ? z.get("name").getAsString() : id;
                String type = z.get("type").getAsString();
                Kind kind = switch (type) {
                    case "surf" -> Kind.SURF;
                    case "proem" -> Kind.PROEM;
                    case "stairs" -> Kind.STAIR;
                    default -> throw new IllegalArgumentException("Неизвестный тип зоны: " + type);
                };
                int[][] rects = z.has("rects") ? toIntMatrix(z.getAsJsonArray("rects")) : new int[0][];
                int[] shape = z.has("shape") ? parseShape(z.getAsJsonArray("shape")) : new int[0];
                int[][] layers = z.has("layers") ? toIntMatrix(z.getAsJsonArray("layers")) : new int[0][];
                Zone zone = new Zone(id, name, kind,
                        z.has("y") ? z.get("y").getAsInt() : 0, rects, shape, layers);
                ZONES.put(id, zone);
                registerCells(zone);
            }
            loaded = true;
            ru.detective.DetectiveMod.LOGGER.info("MansionGrid: {} проходимых блоков", WALKABLE.size());
        } catch (Exception ex) {
            ru.detective.DetectiveMod.LOGGER.error("Ошибка загрузки mansion_grid.json", ex);
            loaded = false;
        }
    }

    /** shape = [kind, ...числа]; kind: line_z=0, line_x=1, rect=2. */
    private static int[] parseShape(JsonArray a) {
        int[] out = new int[a.size()];
        String kind = a.get(0).getAsString();
        out[0] = switch (kind) {
            case "line_z" -> 0;
            case "line_x" -> 1;
            default -> 2;
        };
        for (int i = 1; i < a.size(); i++) out[i] = a.get(i).getAsInt();
        return out;
    }

    private static int[][] toIntMatrix(JsonArray a) {
        int[][] out = new int[a.size()][];
        for (int i = 0; i < a.size(); i++) {
            JsonArray row = a.get(i).getAsJsonArray();
            int[] r = new int[row.size()];
            for (int j = 0; j < row.size(); j++) r[j] = row.get(j).getAsInt();
            out[i] = r;
        }
        return out;
    }

    private static void registerCells(Zone z) {
        switch (z.kind()) {
            case SURF -> {
                for (int[] r : z.rects()) {
                    if (r.length < 4) continue;
                    for (int x = r[0]; x <= r[1]; x++) {
                        for (int zz = r[2]; zz <= r[3]; zz++) {
                            add(new Cell(x, z.y(), zz), z.id());
                        }
                    }
                }
            }
            case PROEM -> {
                int[] s = z.shape();
                int tag = s.length > 0 ? s[0] : 2;
                int y = s.length > 1 ? s[1] : z.y();
                if (tag == 1) {          // line_x: фиксированный Z
                    int zz = s[2];
                    for (int x = s[3]; x <= s[4]; x++) add(new Cell(x, y, zz), z.id());
                } else if (tag == 0) {   // line_z: фиксированный X
                    int x = s[2];
                    for (int zz = s[3]; zz <= s[4]; zz++) add(new Cell(x, y, zz), z.id());
                } else {                 // rect
                    for (int x = s[2]; x <= s[3]; x++) {
                        for (int zz = s[4]; zz <= s[5]; zz++) add(new Cell(x, y, zz), z.id());
                    }
                }
            }
            case STAIR -> {
                for (int[] layer : z.layers()) {
                    int y = layer[0];
                    for (int x = layer[1]; x <= layer[2]; x++) {
                        for (int zz = layer[3]; zz <= layer[4]; zz++) {
                            Cell c = new Cell(x, y, zz);
                            add(c, z.id());
                            STAIRS.add(c);
                        }
                    }
                }
            }
        }
    }

    private static void add(Cell c, String owner) {
        WALKABLE.add(c);
        CELL_OWNER.put(c, owner);
    }

    public static boolean isLoaded() { return loaded; }

    /** Все проходимые клетки (блоки поверхности). */
    public static Set<Cell> walkable() { return WALKABLE; }

    /** true для блоков лестниц: ноги моба стоят В этом блоке (не +1). */
    public static boolean isStair(Cell c) { return STAIRS.contains(c); }

    /** true, если клетка принадлежит дверному проёму. */
    public static boolean isProem(Cell c) {
        String id = CELL_OWNER.get(c);
        Zone z = id == null ? null : ZONES.get(id);
        return z != null && z.kind() == Kind.PROEM;
    }

    /**
     * Центральная клетка проёма: по shape line_x/line_z/rect берём середину
     * диапазона. A* делает эту клетку дешевле остальных клеток проёма.
     */
    public static Cell proemCenter(Cell c) {
        String id = CELL_OWNER.get(c);
        Zone z = id == null ? null : ZONES.get(id);
        if (z == null || z.kind() != Kind.PROEM || z.shape().length < 2) return c;
        int[] s = z.shape();
        int y = s[1];
        int tag = s[0];
        if (tag == 1) return new Cell((s[3] + s[4]) / 2, y, s[2]);         // line_x
        if (tag == 0) return new Cell(s[2], y, (s[3] + s[4]) / 2);         // line_z
        return new Cell((s[2] + s[3]) / 2, y, (s[4] + s[5]) / 2);          // rect
    }
}
