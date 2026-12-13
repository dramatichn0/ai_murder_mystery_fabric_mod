package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;
import ru.detective.DetectiveMod;
import ru.detective.core.game.GamePhase;

import java.util.EnumSet;

/** Бот замечает труп на своём этаже, подходит на 2–3 блока, останавливается и кричит одну реплику. */
public final class CorpseReactionGoal extends Goal {
    private static final int SCAN_TICKS = 10;
    private static final int REPATH_TICKS = 20;
    private static final double DETECT_RADIUS = 24.0;
    private static final double STOP_DISTANCE_SQR = 3.0 * 3.0;
    private static final double APPROACH_SPEED = 1.0;
    private static final int HOLD_TICKS = 20 * 3;

    private final NpcHumanEntity npc;
    private NpcHumanEntity corpse;
    private BlockPos standPoint;
    private MansionPathfinder.Route route;
    private int scanCooldown;
    private int repath;
    private int holdTicks;
    private boolean exclaimed;
    private boolean finished;

    public CorpseReactionGoal(NpcHumanEntity npc) {
        this.npc = npc;
        // MOVE — владеем навигацией; LOOK — смотрим на тело, а не на игроков.
        setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public boolean canUse() {
        if (npc.level().isClientSide() || !npc.isAlive() || npc.isDeadPose()) return false;
        if (!DetectiveMod.isLivingNpc(npc)) return false;
        if (DetectiveMod.isKiller(npc.getUUID())) return false;
        if (DetectiveMod.npcSpeaking(npc.getUUID())) return false;
        var game = DetectiveMod.game();
        if (game == null) return false;
        GamePhase phase = game.snapshot().phase();
        if (phase != GamePhase.HUNT && phase != GamePhase.INVESTIGATION) return false;
        if (--scanCooldown > 0) return false;
        scanCooldown = SCAN_TICKS;

        corpse = DetectiveMod.nearestCorpse(npc, DETECT_RADIUS);
        if (corpse == null) return false;
        // Ровно одна реакция на пару «бот → труп»: повторные проходы молчат.
        if (!DetectiveMod.markCorpseReaction(npc.getUUID(), corpse.getUUID())) return false;
        exclaimed = false;
        finished = false;
        repath = 0;
        holdTicks = 0;
        standPoint = null;
        route = null;
        return true;
    }

    @Override public boolean canContinueToUse() {
        if (!npc.isAlive() || npc.isDeadPose() || !DetectiveMod.isLivingNpc(npc)) return false;
        if (corpse == null || !corpse.isAlive() || !corpse.isDeadPose()) return false;
        var game = DetectiveMod.game();
        if (game == null) return false;
        GamePhase phase = game.snapshot().phase();
        if (phase != GamePhase.HUNT && phase != GamePhase.INVESTIGATION) return false;
        return !finished;
    }

    @Override public void start() {
        npc.getNavigation().stop();
        repath = 0;
    }

    @Override public void tick() {
        if (corpse == null) return;
        npc.getLookControl().setLookAt(corpse, 30.0F, 30.0F);

        if (!exclaimed && npc.distanceToSqr(corpse) > STOP_DISTANCE_SQR) {
            // Только по таймеру: || isDone() перестраивало путь каждый тик.
            if (--repath <= 0) {
                repath = REPATH_TICKS;
                navigateToStandPoint();
            }
            return;
        }

        // Подошли: жёстко останавливаемся и держимся на месте во время реплики.
        npc.stopInPlace();
        if (!exclaimed) {
            exclaimed = true;
            holdTicks = HOLD_TICKS;
            DetectiveMod.onCorpseFound(npc, corpse);
        }
        if (--holdTicks <= 0 && !DetectiveMod.npcSpeaking(npc.getUUID())) finished = true;
    }

    @Override public void stop() {
        npc.getNavigation().stop();
        corpse = null;
        standPoint = null;
        route = null;
        repath = 0;
        holdTicks = 0;
        exclaimed = false;
        finished = false;
    }

    private void navigateToStandPoint() {
        // Точка в 2.5 блока от трупа по направлению к NPC — не встаём вплотную.
        Vec3 delta = npc.position().subtract(corpse.position());
        double len = Math.max(0.0001, Math.hypot(delta.x, delta.z));
        double d = 2.5;
        BlockPos point = new BlockPos((int) Math.floor(corpse.getX() + delta.x / len * d),
                corpse.blockPosition().getY(),
                (int) Math.floor(corpse.getZ() + delta.z / len * d));
        if (!(npc.level() instanceof ServerLevel level)) return;
        if (!MansionNavigation.isClearStandPosition(point, level)) {
            point = corpse.blockPosition();
        }
        if (route == null || !point.equals(standPoint)) {
            standPoint = point;
            route = MansionPathfinder.plan(npc, standPoint, level);
        } else {
            route = MansionPathfinder.consumeWaypoint(npc, route, APPROACH_SPEED);
        }
        MansionPathfinder.navigate(npc, route, APPROACH_SPEED);
    }
}
