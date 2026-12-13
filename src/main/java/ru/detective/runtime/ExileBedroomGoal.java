package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.goal.Goal;
import ru.detective.DetectiveMod;

import java.util.EnumSet;

/** Изгнанный NPC уходит в спальню через общий маршрутизатор и остаётся там неуязвимым. */
public final class ExileBedroomGoal extends Goal {
    private static final int REPATH_TICKS = 10;
    private static final double ARRIVAL_DISTANCE_SQR = 2.25;
    private static final double SPEED = 1.0;

    private final NpcHumanEntity npc;
    private BlockPos destination;
    private MansionPathfinder.Route route;
    private int repath;

    public ExileBedroomGoal(NpcHumanEntity npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override public boolean canUse() {
        return npc.isAlive() && !npc.isDeadPose()
                && DetectiveMod.exileDestination(npc) != null;
    }

    @Override public boolean canContinueToUse() {
        return npc.isAlive() && !npc.isDeadPose() && destination != null;
    }

    @Override public void start() {
        npc.getNavigation().stop();
        destination = DetectiveMod.exileDestination(npc);
        if (destination != null) rebuildRoute();
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        if (destination == null) return;
        if (npc.distanceToSqr(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5)
                <= ARRIVAL_DISTANCE_SQR) {
            sitDown();
            return;
        }
        if (--repath <= 0) {
            repath = REPATH_TICKS;
            if (route == null || !route.reachable()) rebuildRoute();
            else MansionPathfinder.navigate(npc, route, SPEED);
        }
    }

    @Override public void stop() {
        npc.getNavigation().stop();
        destination = null;
        route = null;
        repath = 0;
    }

    private void sitDown() {
        npc.getNavigation().stop();
        npc.setPose(Pose.SITTING);
        npc.setNoAi(true);
        // Задержанный — только по факту прибытия в спальню, а не сразу после голоса.
        DetectiveMod.onExileArrived(npc);
    }

    private void rebuildRoute() {
        if (destination == null || !(npc.level() instanceof ServerLevel level)) return;
        route = MansionPathfinder.plan(npc, destination, level);
        repath = 0;
        MansionPathfinder.navigate(npc, route, SPEED);
    }
}
