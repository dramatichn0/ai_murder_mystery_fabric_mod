package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Path;
import ru.detective.runtime.MansionCellPath.Result;
import ru.detective.runtime.MansionGrid.Cell;

import java.util.ArrayList;
import java.util.List;

/**
 * Единая точка построения маршрутов по особняку.
 *
 * РАНЬШЕ: ванильный A* + waypoint'ы MansionStairs (хардкод, «через угол»).
 * ТЕПЕРЬ: A* по запечённой cell-сетке (MansionGrid) с запретом срезания углов.
 *
 * Контракт Route сохранён, чтобы не переписывать 7 goal'ов:
 *  - fullPath=true  — путь найден cell-A* и помещается в один ванильный Path;
 *  - waypoints      — по-прежнему список BlockPos (теперь это cell-клетки),
 *                     но navigate() использует moveTo(Path), а не moveTo(x,y,z).
 */
public final class MansionPathfinder {
    private MansionPathfinder() { }

    private static final double WAYPOINT_DISTANCE_SQR = 1.0 * 1.0;

    public record Route(boolean fullPath, List<BlockPos> waypoints) {
        public boolean reachable() { return fullPath || !waypoints.isEmpty(); }
    }

    /**
     * Строит путь от моба до цели по cell-сетке. Никогда не возвращает частичный
     * путь — только полный, либо пустой Route.
     */
    public static Route plan(Mob mob, BlockPos destination, ServerLevel level) {
        if (!MansionGrid.isLoaded()) return legacyPlan(mob, destination);

        Cell start = surfaceCell(mob.blockPosition());
        Cell goal = surfaceCell(destination);

        Result result = MansionCellPath.find(start, goal);
        if (!result.reachable()) return new Route(false, List.of());

        List<BlockPos> cells = new ArrayList<>(result.cells().size());
        for (Cell c : result.cells()) cells.add(c.toBlockPos());
        return new Route(true, List.copyOf(cells));
    }

    /** Fallback, если JSON не загрузился: ванильный A*. */
    private static Route legacyPlan(Mob mob, BlockPos destination) {
        Path direct = mob.getNavigation().createPath(destination, 0);
        if (direct != null && direct.canReach()) return new Route(true, List.of(destination));
        return new Route(false, List.of());
    }

    /**
     * Ведёт моба по маршруту. Ключевое отличие от старой версии:
     * используем moveTo(Path), а НЕ moveTo(double,double,double,double).
     *
     * Почему: в Minecraft 26.1.2 moveTo(x,y,z) выставляет targetPos, из-за чего
     * PathNavigation.recomputePath() (раз в 20 тиков) перезаписывает наш путь
     * ванильным A* — и моб снова лезет «через угол». moveTo(Path) targetPos
     * НЕ трогает, поэтому cell-путь живёт, пока мы его не сменим.
     */
    public static boolean navigate(Mob mob, Route route, double speed) {
        if (!route.reachable() || route.waypoints().isEmpty()) return false;

        // Строим Path из ВСЕХ cell'ов маршрута с типом WALKABLE_DOOR (не срезаем углы).
        BlockPos last = route.waypoints().get(route.waypoints().size() - 1);
        Result full = MansionCellPath.find(surfaceCell(mob.blockPosition()), surfaceCell(last));
        Path path = MansionCellPath.toVanillaPath(full);
        if (path == null) return false;

        // ВАЖНО: не вызываем stop() — он обнуляет путь и сбрасывает speedModifier.
        mob.getNavigation().moveTo(path, speed);
        return true;
    }

    /**
     * Продвигает waypoint, если моб дошёл до первого. Для cell-маршрута
     * fullPath=true, поэтому это no-op (весь путь уже в Path).
     */
    public static Route consumeWaypoint(Mob mob, Route route, double speed) {
        if (route.fullPath() || route.waypoints().isEmpty()) return route;
        BlockPos next = route.waypoints().get(0);
        if (mob.distanceToSqr(next.getX() + 0.5, next.getY(), next.getZ() + 0.5)
                > WAYPOINT_DISTANCE_SQR) return route;
        List<BlockPos> rest = new ArrayList<>(route.waypoints());
        rest.remove(0);
        Route updated = new Route(false, List.copyOf(rest));
        if (speed > 0.0) navigate(mob, updated, speed);
        return updated;
    }

    /**
     * Блок поверхности по позиции моба/цели. mob.blockPosition() — это блок
     * НОГ (feet), а сетка хранит блок ПОД ногами. Для лестниц они совпадают,
     * для пола — отличаются на 1.
     */
    private static Cell surfaceCell(BlockPos p) {
        Cell feet = new Cell(p.getX(), p.getY(), p.getZ());
        if (MansionGrid.walkable().contains(feet)) return feet;      //already surface/stair
        Cell below = new Cell(p.getX(), p.getY() - 1, p.getZ());
        return MansionGrid.walkable().contains(below) ? below : feet;
    }
}
