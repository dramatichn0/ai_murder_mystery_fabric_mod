package ru.detective.runtime;

import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import org.junit.jupiter.api.Test;
import ru.detective.runtime.MansionCellPath.Result;
import ru.detective.runtime.MansionGrid.Cell;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Регрессионный тест на главную жалобу: охотник должен идти по клеткам,
 * а не «дотягиваться через угол» к цели за стеной.
 */
class MansionHuntRouteTest {

    @Test
    void huntRouteFollowsCellsThroughDoorwayNotThroughWall() {
        // Охотник в кафетерии 1, жертва в прихожей. Прямая линия идёт через
        // стену (Z=33, X=-64..-61 — единственный проём).
        Cell hunter = new Cell(-60, 0, 42);
        Cell prey = new Cell(-60, 0, 20);

        Result r = MansionCellPath.find(hunter, prey);
        assertTrue(r.reachable(), "маршрут охотника должен существовать");

        // Путь обязан пройти через проём Z=33 (а не напрямую сквозь стену).
        boolean throughDoor = r.cells().stream().anyMatch(c -> c.z() == 33 && c.y() == 0);
        assertTrue(throughDoor, "путь должен идти через дверной проём Z=33");

        // Каждый шаг — ровно на 1 клетку по одной оси (никаких диагоналей/углов).
        for (int i = 1; i < r.cells().size(); i++) {
            Cell a = r.cells().get(i - 1), b = r.cells().get(i);
            int dist = Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
            assertEquals(1, dist, "шаг должен быть ровно на 1 соседнюю клетку");
        }
    }

    @Test
    void huntRouteAcrossFloorsUsesRealStairs() {
        // Охотник на 1 этаже, жертва на 2 — путь обязан пройти через
        // лестничные блоки Y=1..4 и Y=5..7.
        Result r = MansionCellPath.find(new Cell(-30, 0, 25), new Cell(-60, 7, 17));
        assertTrue(r.reachable());

        Set<Integer> visitedY = new HashSet<>();
        r.cells().forEach(c -> visitedY.add(c.y()));
        assertTrue(visitedY.contains(1) || visitedY.contains(2) || visitedY.contains(3),
                "должны быть ступени нижней лестницы");
        assertTrue(visitedY.contains(4), "должна быть площадка Y=4");
        assertTrue(visitedY.contains(5) || visitedY.contains(6), "должны быть ступени верхней лестницы");
        assertTrue(visitedY.contains(7), "должен быть 2 этаж");
    }

    @Test
    void allVanillaPathNodesForbidCornerCutting() {
        Result r = MansionCellPath.find(new Cell(-60, 0, 42), new Cell(-60, 0, 20));
        assertTrue(r.reachable());
        Path path = MansionCellPath.toVanillaPath(r);
        assertNotNull(path);
        for (int i = 0; i < path.getNodeCount(); i++) {
            assertEquals(PathType.WALKABLE_DOOR, path.getNode(i).type,
                    "каждый узел должен запрещать ванили срезать угол");
        }
    }

    @Test
    void vanillaPathNodesUseFeetYNotSurfaceY() {
        // Главная причина «крутимся на месте»: node.y — это воздушный блок над опорой.
        // Для пола surface Y=0 => node.y=1. Для ступени Y=1 => node.y=2 (иначе
        // getGroundY() смотрит блок ниже и прыжок не срабатывает).
        Result floor = MansionCellPath.find(new Cell(-60, 0, 42), new Cell(-59, 0, 42));
        assertTrue(floor.reachable());
        Path p = MansionCellPath.toVanillaPath(floor);
        for (int i = 0; i < p.getNodeCount(); i++) {
            assertEquals(1, p.getNode(i).y, "узел пола должен стоять на feet Y=1");
        }

        Result stair = MansionCellPath.find(new Cell(-36, 1, 28), new Cell(-35, 2, 28));
        assertTrue(stair.reachable());
        Path ps = MansionCellPath.toVanillaPath(stair);
        assertEquals(2, ps.getNode(0).y, "ступень Y=1 => node.y=2");
        assertEquals(3, ps.getNode(1).y, "ступень Y=2 => node.y=3");
    }

    @Test
    void killerSwingIsRegisteredEveryContactTickOffModulo() {
        // Регрессия: LAST_SWING ставился только при now%20==0, поэтому
        // DetectiveMod.swungRecently был false в大多数 тиков контакта и
        // убийство NPC ждало до 1 с после сближения (или не случалось вовсе).
        java.util.UUID killer = java.util.UUID.randomUUID();
        KillerHuntGoal.clearSwing(killer);
        KillerHuntGoal.registerSwing(killer, 17L); // контакт начался в "не свой" тик
        assertTrue(KillerHuntGoal.swungRecently(killer, 18L),
                "удар должен считаться свежим на следующем же тике контакта");
        assertTrue(KillerHuntGoal.swungRecently(killer, 36L));
        assertFalse(KillerHuntGoal.swungRecently(killer, 38L), "через 20+ тиков удар протух");
        KillerHuntGoal.clearSwing(killer);
        assertFalse(KillerHuntGoal.swungRecently(killer, 38L));
    }

    @Test
    void npcNavigationOverridesCornerCutting() throws Exception {
        // Гарантия не только на уровне Node.type, но и на уровне навигации моба:
        // MansionNavigationController переопределяет оба рычага срезания углов.
        var cut = MansionNavigationController.class.getDeclaredMethod("canCutCorner", PathType.class);
        assertEquals(boolean.class, cut.getReturnType());
        assertEquals(MansionNavigationController.class, cut.getDeclaringClass());

        var direct = MansionNavigationController.class.getDeclaredMethod(
                "canMoveDirectly", net.minecraft.world.phys.Vec3.class,
                net.minecraft.world.phys.Vec3.class);
        assertEquals(MansionNavigationController.class, direct.getDeclaringClass());

        var createNav = NpcHumanEntity.class.getDeclaredMethod(
                "createNavigation", net.minecraft.world.level.Level.class);
        assertEquals(NpcHumanEntity.class, createNav.getDeclaringClass());
    }
}
