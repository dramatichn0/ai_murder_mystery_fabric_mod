package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import ru.detective.DetectiveMod;
import ru.detective.core.casefile.MansionRoom;

/**
 * Приоритетная цель сбора: в фазе MEETING каждый живой NPC обязан оказаться
 * в главном зале. Цель владеет навигацией (Flag.MOVE) и намеренно игнорирует
 * речь, трупы и свидания — сбор важнее любого другого поведения.
 *
 * Маршрут строится через MansionPathfinder: ванильный A*, при недостижимости —
 * пошаговый путь через комнату и лестничные waypoint'ы. Телепорт — только если
 * NPC физически застрял и не может сдвинуться с места.
 */
public final class GatherMeetingGoal extends Goal {
    private static final int REPATH_TICKS = 10;
    private static final double ARRIVAL_DISTANCE_SQR = 0.25 * 0.25;
    private static final int STUCK_AFTER_TICKS = 200;
    private static final int TELEPORT_AFTER_TICKS = 500;
    private static final double RUN_SPEED = 1.0;

    private final NpcHumanEntity npc;
    private final BlockPos.MutableBlockPos lastPos = new BlockPos.MutableBlockPos();
    private BlockPos destination;
    private MansionPathfinder.Route route;
    private int repath;
    private int stuckTicks;

    public GatherMeetingGoal(NpcHumanEntity npc) {
        this.npc = npc;
        setFlags(java.util.EnumSet.of(Goal.Flag.MOVE));
    }

    @Override public boolean canUse() {
        return meetingActive()
                && npc.isAlive()
                && !npc.isDeadPose()
                && DetectiveMod.isLivingNpc(npc)
                && DetectiveMod.hallSlotFor(npc) != null;
    }

    @Override public void start() {
        repath = 0;
        stuckTicks = 0;
        lastPos.set(npc.blockPosition());
        npc.clearDateAssignment();
        npc.getNavigation().stop();
        npc.setSprinting(true);
        destination = DetectiveMod.hallSlotFor(npc);
        if (destination != null) rebuildRoute();
    }

    @Override public boolean canContinueToUse() {
        return meetingActive() && npc.isAlive() && !npc.isDeadPose()
                && DetectiveMod.isLivingNpc(npc) && destination != null;
    }

    // Навигация и MoveControl обновляются каждый тик; goal обязана делать то же,
    // иначе команда moveTo приходит через тик и движение рвётся на рывки.
    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        if (destination == null || route == null) return;
        if (atDestination()) {
            npc.getNavigation().stop();
            npc.setSprinting(false);
            return;
        }

        route = MansionPathfinder.consumeWaypoint(npc, route, RUN_SPEED);

        // Считаем реальный простой. Если NPC идёт — счётчик сбрасывается.
        if (npc.distanceToSqr(lastPos.getX() + 0.5, lastPos.getY(), lastPos.getZ() + 0.5) > 0.25) {
            lastPos.set(npc.blockPosition());
            stuckTicks = 0;
        } else if (++stuckTicks >= TELEPORT_AFTER_TICKS) {
            teleportToHall();
            return;
        } else if (stuckTicks == STUCK_AFTER_TICKS) {
            // Пошли в обход через лестницы, если ещё не делали этого.
            rebuildRoute();
        }

        // rebuildRoute() уже вызывает navigate() и сбрасывает repath в 0.
        // Повторный navigate() в том же тике перестраивал A* дважды и обнулял
        // speedModifier — отсюда «улитки» на сборe. Навигируем только по таймеру.
        if (--repath <= 0) {
            repath = REPATH_TICKS;
            navigate();
        }
    }

    @Override public void stop() {
        npc.getNavigation().stop();
        npc.setSprinting(false);
        destination = null;
        route = null;
        repath = 0;
        stuckTicks = 0;
    }

    private boolean meetingActive() {
        var game = DetectiveMod.game();
        return game != null && game.snapshot().phase() == ru.detective.core.game.GamePhase.MEETING;
    }

    private boolean atDestination() {
        return npc.distanceToSqr(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5)
                <= ARRIVAL_DISTANCE_SQR;
    }

    private void rebuildRoute() {
        if (!(npc.level() instanceof ServerLevel level)) return;
        route = MansionPathfinder.plan(npc, destination, level);
        // Недостижимый маршрут НЕ подменяем «прямым» — это заставляло NPC
        // упираться в стену. Общий роутер уже вернул путь через комнату/лестницы.
        repath = 0;
        navigate();
    }

    private void navigate() {
        MansionPathfinder.navigate(npc, route, RUN_SPEED);
    }

    private void teleportToHall() {
        if (!(npc.level() instanceof ServerLevel level)) return;
        BlockPos slot = DetectiveMod.hallSlotFor(npc);
        if (slot == null) return;
        // Перед телепортом пробуем любой другой достижимый слот в зале.
        var hall = MansionRoom.all().stream().filter(r -> r.id().equals("great_hall")).findFirst().orElse(null);
        if (hall != null) {
            var alternative = MansionNavigation.nearestReachableStand(npc, hall, level);
            if (alternative.isPresent() && !alternative.get().equals(slot)) {
                destination = alternative.get();
                stuckTicks = 0;
                rebuildRoute();
                return;
            }
        }
        npc.getNavigation().stop();
        npc.setPos(slot.getX() + 0.5, slot.getY(), slot.getZ() + 0.5);
        destination = slot;
        lastPos.set(npc.blockPosition());
        stuckTicks = 0;
        rebuildRoute();
    }
}
