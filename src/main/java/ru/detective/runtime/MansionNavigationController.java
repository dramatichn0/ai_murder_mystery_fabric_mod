package ru.detective.runtime;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;

/**
 * Навигация NPC особняка: жёстко запрещает срезание углов.
 *
 * Ванильный PathNavigation.followThePath() умеет «подтягивать» моба к следующему
 * waypoint'у по направлению движения (shouldTargetNextNodeInDirection), из-за
 * чего моб режет угол и упирается в стену даже при корректном Path.
 *
 * Здесь переопределены оба рычага:
 *  - canCutCorner()   → false для любого типа узла;
 *  - canMoveDirectly()→ false (в 26.1.2 базовый и так false, но фиксируем явно).
 *
 * Обычный A* (двери, mebel) при этом продолжает работать через super — мы
 * меняем только «прядение» по уже построенному пути.
 */
public final class MansionNavigationController extends GroundPathNavigation {
    public MansionNavigationController(Mob mob, Level level) {
        super(mob, level);
    }

    @Override
    public boolean canCutCorner(PathType pathType) {
        return false;
    }

    @Override
    protected boolean canMoveDirectly(Vec3 from, Vec3 to) {
        return false;
    }
}
