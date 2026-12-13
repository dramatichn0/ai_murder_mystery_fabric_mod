package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import ru.detective.DetectiveMod;

import java.util.EnumSet;

/**
 * В последние 5 секунд голосования NPC быстро разбегаются по разным комнатам.
 * Цель владеет навигацией и имеет приоритет выше обычного блуждания, охоты и
 * свиданий: в этот момент важнее успеть занять свою точку.
 */
public final class FleeRoomsGoal extends Goal {
    private static final int REPATH_TICKS = 5;
    private static final int ARRIVAL_DISTANCE_SQR = 2 * 2;
    private static final double FLEE_SPEED = 1.0;

    private final NpcHumanEntity npc;
    private BlockPos destination;
    private MansionPathfinder.Route route;
    private int repath;

    public FleeRoomsGoal(NpcHumanEntity npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override public boolean canUse() {
        return DetectiveMod.game() != null
                && DetectiveMod.isFleeWindow(DetectiveMod.game().snapshot())
                && npc.isAlive()
                && !npc.isDeadPose()
                && DetectiveMod.isLivingNpc(npc)
                && !DetectiveMod.isExiled(npc.getUUID())
                && DetectiveMod.fleeSlotFor(npc) != null;
    }

    @Override public void start() {
        // Свидание и сбор больше не актуальны — освобождаем навигацию под рывок.
        npc.clearDateAssignment();
        npc.getNavigation().stop();
        npc.setSprinting(true);
        destination = DetectiveMod.fleeSlotFor(npc);
        if (destination != null) rebuildRoute();
    }

    @Override public boolean canContinueToUse() {
        return DetectiveMod.game() != null
                && DetectiveMod.isFleeWindow(DetectiveMod.game().snapshot())
                && npc.isAlive()
                && !npc.isDeadPose()
                && DetectiveMod.isLivingNpc(npc)
                && !DetectiveMod.isExiled(npc.getUUID())
                && destination != null;
    }

    // Навигация обновляется каждый тик — без этого разбег шёл рывками.
    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        // Если убийца уже рядом — перестаём разбегаться и даём себя догнать.
        if (DetectiveMod.isHunterNear(npc, 8.0)) {
            npc.getNavigation().stop();
            npc.setSprinting(false);
            return;
        }
        // Каждые ~4 с сервер перетасовывает комнаты — подхватываем новую точку,
        // иначе бот дошёл до старой и встал столбиком до конца охоты.
        net.minecraft.core.BlockPos assigned = DetectiveMod.fleeSlotFor(npc);
        if (assigned == null) return;
        if (!assigned.equals(destination)) {
            // Смена слота: rebuildRoute() сам вызывает navigate(). Ниже в этом
            // тике навигировать больше не надо — двойной moveTo перестраивал A*.
            destination = assigned;
            rebuildRoute();
            return;
        }
        if (npc.distanceToSqr(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5)
                <= ARRIVAL_DISTANCE_SQR) {
            npc.getNavigation().stop();
            npc.setSprinting(false);
            return;
        }
        if (route != null && route.reachable()) route = MansionPathfinder.consumeWaypoint(npc, route, FLEE_SPEED);
        // Только по таймеру. Раньше условие || isDone() заставляло перестраивать
        // путь каждый тик после завершения — «улитка» при разбеге.
        if (--repath <= 0) {
            repath = REPATH_TICKS;
            if (route == null || !route.reachable()) rebuildRoute();
            else MansionPathfinder.navigate(npc, route, FLEE_SPEED);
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
        MansionPathfinder.navigate(npc, route, FLEE_SPEED);
    }
}
