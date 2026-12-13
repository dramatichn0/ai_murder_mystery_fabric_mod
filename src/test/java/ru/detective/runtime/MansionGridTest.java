package ru.detective.runtime;

import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import org.junit.jupiter.api.Test;
import ru.detective.runtime.MansionCellPath.Result;
import ru.detective.runtime.MansionGrid.Cell;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Тесты запечённой cell-сетки и A* по ней. */
class MansionGridTest {

    @Test
    void gridLoadsAndIsConnected() {
        assertTrue(MansionGrid.isLoaded(), "mansion_grid.json должен загрузиться");
        assertFalse(MansionGrid.walkable().isEmpty());
        assertTrue(MansionGrid.walkable().size() > 3000);
    }

    @Test
    void astarFindsPathAcrossGroundFloor() {
        // Кафетерий 1 (-70,0,42) -> главный зал (-45,0,25)
        Result r = MansionCellPath.find(new Cell(-70, 0, 42), new Cell(-45, 0, 25));
        assertTrue(r.reachable(), "путь по 1 этажу должен существовать");
        assertTrue(r.cells().size() > 10);
        assertEquals(new Cell(-70, 0, 42), r.cells().get(0));
        assertEquals(new Cell(-45, 0, 25), r.cells().get(r.cells().size() - 1));
    }

    @Test
    void astarFindsPathAcrossFloors() {
        // 1 этаж (кухня) -> 2 этаж (спальня 2) через лестницы
        Result r = MansionCellPath.find(new Cell(-10, 0, 10), new Cell(-60, 7, 17));
        assertTrue(r.reachable(), "путь 1->2 этаж через лестницы должен существовать");
        // путь обязан пройти через площадку Y=4 и лестничные блоки
        assertTrue(r.cells().stream().anyMatch(c -> c.y() == 4), "должна быть площадка Y=4");
        assertTrue(r.cells().stream().anyMatch(c -> c.y() >= 5 && c.y() <= 7), "должна быть лестница на 2 этаж");
    }

    @Test
    void astarNeverUsesDiagonalShortcut() {
        // Все соседние клетки в пути отличаются только по одной горизонтальной оси
        Result r = MansionCellPath.find(new Cell(-70, 0, 42), new Cell(-45, 0, 25));
        assertTrue(r.reachable());
        for (int i = 1; i < r.cells().size(); i++) {
            Cell a = r.cells().get(i - 1), b = r.cells().get(i);
            int dx = Math.abs(a.x() - b.x());
            int dy = Math.abs(a.y() - b.y());
            int dz = Math.abs(a.z() - b.z());
            assertTrue(dx + dy + dz <= 2, "шаг не должен быть диагональным через угол");
            assertTrue(dx <= 1 && dy <= 1 && dz <= 1, "шаг <= 1 по каждой оси");
        }
    }

    @Test
    void vanillaPathDisablesCornerCutting() {
        Result r = MansionCellPath.find(new Cell(-70, 0, 42), new Cell(-69, 0, 42));
        assertTrue(r.reachable());
        Path path = MansionCellPath.toVanillaPath(r);
        assertNotNull(path);
        assertTrue(path.getNodeCount() >= 2);
        for (int i = 0; i < path.getNodeCount(); i++) {
            Node n = path.getNode(i);
            // WALKABLE_DOOR => PathNavigation.canCutCorner() == false
            assertEquals(PathType.WALKABLE_DOOR, n.type);
        }
    }
}
