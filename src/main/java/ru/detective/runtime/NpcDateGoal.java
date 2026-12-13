package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import ru.detective.DetectiveMod;

import java.util.EnumSet;

/** Свидание: NPC идёт в общую точку с напарником через общий маршрутизатор особняка. */
public final class NpcDateGoal extends Goal {
    private static final int REPATH_TICKS = 20;
    private static final double DATE_SPEED = 1.0;

    private final NpcHumanEntity npc;
    private BlockPos destination;
    private MansionPathfinder.Route route;
    private int repath;

    public NpcDateGoal(NpcHumanEntity npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override public boolean canUse() {
        return npc.hasDateAssignment()
                && npc.isAlive() && !npc.isDeadPose()
                && !DetectiveMod.npcSpeaking(npc.getUUID());
    }

    @Override public boolean canContinueToUse() {
        if (!npc.hasDateAssignment()) return false;
        return !DetectiveMod.npcSpeaking(npc.getUUID());
    }

    @Override public void start() {
        npc.getNavigation().stop();
        destination = npc.dateDestination();
        if (destination != null) rebuildRoute();
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        BlockPos slot = npc.dateDestination();
        if (slot == null) return;
        if (!slot.equals(destination)) {
            // rebuildRoute() уже навигирует; в этом тике больше не дёргаем moveTo.
            destination = slot;
            rebuildRoute();
            return;
        }
        if (--repath <= 0) {
            repath = REPATH_TICKS;
            if (route == null || !route.reachable()) rebuildRoute();
            else MansionPathfinder.navigate(npc, route, DATE_SPEED);
        }
    }

    @Override public void stop() {
        npc.getNavigation().stop();
        destination = null;
        route = null;
        repath = 0;
    }

    private void rebuildRoute() {
        if (destination == null || !(npc.level() instanceof ServerLevel level)) return;
        route = MansionPathfinder.plan(npc, destination, level);
        repath = 0;
        MansionPathfinder.navigate(npc, route, DATE_SPEED);
    }
}
