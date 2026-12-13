package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import ru.detective.DetectiveMod;

import java.util.EnumSet;

/**
 * Побег убийцы после устранения жертвы. Привязан к таймеру-флагу, а не к фазе HUNT,
 * чтобы пережить досрочное завершение охоты.
 */
public final class KillerEscapeGoal extends Goal {
    private static final int REPATH_TICKS = 10;
    private static final int ARRIVAL_DISTANCE_SQR = 2 * 2;
    private static final double ESCAPE_SPEED = 1.0;

    private final NpcHumanEntity npc;
    private BlockPos destination;
    private MansionPathfinder.Route route;
    private int repath;

    public KillerEscapeGoal(NpcHumanEntity npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override public boolean canUse() {
        return DetectiveMod.isKillerEscapeActive()
                && npc.isAlive() && !npc.isDeadPose()
                && DetectiveMod.isKiller(npc.getUUID())
                && DetectiveMod.killerEscapeSlot(npc) != null;
    }

    @Override public void start() {
        npc.getNavigation().stop();
        npc.setSprinting(true);
        destination = DetectiveMod.killerEscapeSlot(npc);
        if (destination != null) rebuildRoute();
    }

    @Override public boolean canContinueToUse() {
        return DetectiveMod.isKillerEscapeActive()
                && npc.isAlive() && !npc.isDeadPose()
                && destination != null;
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        if (destination == null) return;
        if (npc.distanceToSqr(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5)
                <= ARRIVAL_DISTANCE_SQR) {
            npc.getNavigation().stop();
            npc.setSprinting(false);
            return;
        }
        if (route != null && route.reachable()) route = MansionPathfinder.consumeWaypoint(npc, route, ESCAPE_SPEED);
        // Только по таймеру: rebuildRoute() уже навигирует, а || isDone()
        // перестраивал путь каждый тик и сбрасывал скорость.
        if (--repath <= 0) {
            repath = REPATH_TICKS;
            if (route == null || !route.reachable()) rebuildRoute();
            else MansionPathfinder.navigate(npc, route, ESCAPE_SPEED);
        }
    }

    @Override public void stop() {
        npc.getNavigation().stop();
        npc.setSprinting(false);
        destination = null;
        route = null;
        repath = 0;
    }

    private void rebuildRoute() {
        if (destination == null || !(npc.level() instanceof ServerLevel level)) return;
        route = MansionPathfinder.plan(npc, destination, level);
        repath = 0;
        MansionPathfinder.navigate(npc, route, ESCAPE_SPEED);
    }
}
