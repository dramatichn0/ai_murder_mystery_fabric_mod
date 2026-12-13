package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import ru.detective.runtime.MansionGrid.Cell;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * A* по запечённой cell-сетке особняка (MansionGrid).
 *
 * Отличие от ванильного A*:
 *  - ходит ТОЛЬКО по реальным surf/proem/stairs-клеткам;
 *  - проёмы предпочитает проходить по СЕРЕДИНЕ (дешёвле край, не цепляем косяк);
 *  - на лестницах идёт «ступенька за ступеньку» по X с любым сдвигом Y,
 *    пока лестница не закончится;
 *  - на полу не срезает углы: только 4-связные соседи;
 *  - возвращает только ПОЛНЫЙ путь (никогда частичный).
 *
 * Результат превращается в ванильный {@link Path} с типом узла
 * {@link PathType#WALKABLE_DOOR}: в Minecraft 26.1.2 PathNavigation.canCutCorner()
 * возвращает false для этого типа, поэтому моб идёт строго по нашим клеткам
 * и не пытается «дотянуться через угол».
 */
public final class MansionCellPath {
    private MansionCellPath() { }

    /** Результат: список stand-клеток от старта до цели (включая обе). */
    public record Result(boolean found, List<Cell> cells) {
        public boolean reachable() { return found && !cells.isEmpty(); }
    }

    // Стоимость шага. Диагоналей намеренно нет — они создают проход через угол.
    private static final float STEP_COST = 1.0f;
    private static final float Y_COST = 2.5f;   // штраф за смену этажа/ступени

    /** 4 горизонтальных соседа. Диагонали НЕ используем — это убирает проход через угол. */
    private static final int[] DX = {1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 1, -1};

    public static Result find(Cell start, Cell goal) {
        if (!MansionGrid.isLoaded()) return new Result(false, List.of());
        Set<Cell> walk = MansionGrid.walkable();
        Cell s = start, t = goal;
        if (!walk.contains(s) || !walk.contains(t)) {
            // Старт/цель могут быть на 1 выше поверхности (feet) — нормализуем.
            s = snapToWalk(s, walk);
            t = snapToWalk(t, walk);
            if (s == null || t == null) return new Result(false, List.of());
        }
        final Cell startCell = s;
        final Cell goalCell = t;

        Map<Cell, Float> g = new HashMap<>();
        Map<Cell, Cell> cameFrom = new HashMap<>();
        Set<Cell> closed = new HashSet<>();
        PriorityQueue<Cell> open = new PriorityQueue<>(
                Comparator.comparingDouble(c -> g.getOrDefault(c, Float.MAX_VALUE) + heuristic(c, goalCell)));

        g.put(startCell, 0.0f);
        open.add(startCell);

        int visited = 0;
        final int MAX_VISITED = 6000; // сетка ~3300 клеток; запас
        while (!open.isEmpty() && visited++ < MAX_VISITED) {
            Cell cur = open.poll();
            if (!closed.add(cur)) continue;
            if (cur.equals(goalCell)) return new Result(true, reconstruct(cameFrom, cur));

            for (Cell nb : neighbors(cur, walk)) {
                if (closed.contains(nb)) continue;
                float cost = stepCost(cur, nb);
                // Клетки проёма дешевле, а его середина — ещё дешевле:
                // A* сам выберет середину двери, не цепляя косяк.
                if (MansionGrid.isProem(nb)) {
                    cost *= 0.5f;
                    if (nb.equals(MansionGrid.proemCenter(nb))) cost *= 0.5f;
                }
                float tentative = g.get(cur) + cost;
                if (tentative < g.getOrDefault(nb, Float.MAX_VALUE)) {
                    g.put(nb, tentative);
                    cameFrom.put(nb, cur);
                    open.add(nb);
                }
            }
        }
        return new Result(false, List.of());
    }

    /** Ближайшая проходимая клетка к заданной (сосед в радиусе 1 по всем осям). */
    private static Cell snapToWalk(Cell c, Set<Cell> walk) {
        if (walk.contains(c)) return c;
        for (int dy : new int[]{0, -1, 1}) {
            for (int dx : new int[]{0, -1, 1}) {
                for (int dz : new int[]{0, -1, 1}) {
                    Cell cand = new Cell(c.x() + dx, c.y() + dy, c.z() + dz);
                    if (walk.contains(cand)) return cand;
                }
            }
        }
        return null;
    }

    /**
     * Соседи по сетке.
     *  - На ЛЕСТНИЦЕ: просто шаг вперёд по X на 1 с любым сдвигом Y (ступенька),
     *    пока лестница не закончится. Плюс чистый up/down рядом.
     *  - На ПОЛУ: только 4-связные соседи (без диагоналей — не режем угол).
     *    Вертикальный переход возможен только если он ведёт на лестницу/двор.
     */
    private static List<Cell> neighbors(Cell c, Set<Cell> walk) {
        List<Cell> out = new ArrayList<>(8);
        boolean onStairs = MansionGrid.isStair(c);

        // Чистый вертикальный переход (ступень на месте) — везде.
        Cell up = new Cell(c.x(), c.y() + 1, c.z());
        Cell down = new Cell(c.x(), c.y() - 1, c.z());
        if (walk.contains(up)) out.add(up);
        if (walk.contains(down)) out.add(down);

        for (int d = 0; d < 4; d++) {
            int nx = c.x() + DX[d], nz = c.z() + DZ[d];
            Cell same = new Cell(nx, c.y(), nz);
            if (walk.contains(same)) out.add(same);
            if (onStairs) {
                // Лестница: X-шаг со сдвигом Y — это нормальная ступенька.
                Cell rise = new Cell(nx, c.y() + 1, nz);
                Cell drop = new Cell(nx, c.y() - 1, nz);
                if (walk.contains(rise)) out.add(rise);
                if (walk.contains(drop)) out.add(drop);
            } else {
                // Стык пола с лестницей/двором: горизонтальный сосед со сменой Y
                // на 1. Только если он ведёт на ЛЕСТНИЦУ или вниз (двор), не
                // между обычными surf-клетками — иначе появится проход через угол.
                Cell rise = new Cell(nx, c.y() + 1, nz);
                Cell drop = new Cell(nx, c.y() - 1, nz);
                if (MansionGrid.isStair(rise) || MansionGrid.isStair(drop)) {
                    if (walk.contains(rise)) out.add(rise);
                    if (walk.contains(drop)) out.add(drop);
                } else if (walk.contains(drop)) {
                    // Спуск во двор через край (surface Y=0 -> -1).
                    out.add(drop);
                }
            }
        }
        return out;
    }

    /** На лестнице сдвиг Y — часть шага, не штрафуем его. */
    private static float stepCost(Cell a, Cell b) {
        if (MansionGrid.isStair(a) || MansionGrid.isStair(b)) return STEP_COST;
        return b.y() != a.y() ? Y_COST : STEP_COST;
    }

    private static float heuristic(Cell a, Cell b) {
        float dx = Math.abs(a.x() - b.x());
        float dz = Math.abs(a.z() - b.z());
        float dy = Math.abs(a.y() - b.y());
        return Math.max(dx, dz) + dy * Y_COST;
    }

    private static List<Cell> reconstruct(Map<Cell, Cell> cameFrom, Cell end) {
        Deque<Cell> path = new ArrayDeque<>();
        Cell cur = end;
        while (cur != null) {
            path.addFirst(cur);
            cur = cameFrom.get(cur);
        }
        return List.copyOf(path);
    }

    /**
     * Превращает cell-путь в ванильный Path.
     *
     * ВАЖНО про Y (проверено по байткоду Minecraft 26.1.2):
     * {@code Path.getEntityPosAtNode()} берёт {@code node.y} КАК ЕСТЬ (это Y
     * воздушного блока, где находятся ноги), а {@code getGroundY()} смотрит блок
     * НИЖЕ и берёт {@code getFloorLevel()} опоры.
     *
     * Для ЛЮБОЙ клетки (surf/proem/stairs) опора лежит на {@code cell.y}, значит
     * ноги моба должны быть в блоке {@code cell.y + 1}. Даже для stepping_stones:
     * их коллайзор — 1px сверху блока, floorLevel = blockY + 1/16, и если node.y
     * поставить равным blockY, блок ниже окажется воздухом/другой ступенью,
     * прыжок не сработает и моб начнёт вращаться на месте.
     *
     * Зазор до цели: |(blockY+1/16) - (blockY+1)| = 0.9375 < 1.0 — ваниль
     * принимает узел. Ковёр добавляет ~0.0625 → ровно 1.0; поэтому ковры над
     * опорой игнорируются в MansionNavigation.isIgnorableDecoration.
     */
    public static Path toVanillaPath(Result result) {
        if (!result.reachable()) return null;
        List<Node> nodes = new ArrayList<>(result.cells().size());
        for (Cell c : result.cells()) {
            Node n = new Node(c.x(), c.y() + 1, c.z());
            n.type = PathType.WALKABLE_DOOR; // ключ: не срезаем углы
            nodes.add(n);
        }
        Cell last = result.cells().get(result.cells().size() - 1);
        return new Path(nodes, new BlockPos(last.x(), last.y() + 1, last.z()), true);
    }
}
