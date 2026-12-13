package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import ru.detective.DetectiveMod;
import ru.detective.core.game.GamePhase;

import java.util.EnumSet;

/**
 * Преследует выбранную сервером жертву охоты.
 *
 * Маршрут строится по запечённой cell-сетке (MansionPathfinder): охотник идёт
 * строго по клеткам комнат, проёмов и лестниц, а не напрямую через стены.
 */
public final class KillerHuntGoal extends Goal {
    private static final int REPATH_TICKS = 10;
    private static final double HUNT_SPEED = 1.1;

    private final NpcHumanEntity killer;
    private Entity target;
    private BlockPos targetBlock;
    private MansionPathfinder.Route route;
    private int repathCooldown;

    public KillerHuntGoal(NpcHumanEntity killer) {
        this.killer = killer;
        setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override public boolean canUse() {
        if (!isHuntActive() || !DetectiveMod.isKiller(killer.getUUID())) return false;
        target = DetectiveMod.huntPrey(killer.getUUID());
        if (target == null || !target.isAlive() || target.level() != killer.level()) return false;
        if (target instanceof NpcHumanEntity npc && DetectiveMod.isKiller(npc.getUUID())) return false;
        if (target instanceof net.minecraft.world.entity.player.Player player
                && !DetectiveMod.game().isLivingInvestigator(player.getUUID())) return false;
        if (target instanceof NpcHumanEntity npc && !DetectiveMod.isLivingNpc(npc)) return false;
        return true;
    }

    @Override public boolean canContinueToUse() {
        if (!isHuntActive() || target == null || !target.isAlive() || target.level() != killer.level()) return false;
        Entity selected = DetectiveMod.huntPrey(killer.getUUID());
        return selected != null && target.getUUID().equals(selected.getUUID())
                && (target instanceof NpcHumanEntity npc && DetectiveMod.isLivingNpc(npc)
                || target instanceof net.minecraft.world.entity.player.Player player
                && DetectiveMod.game() != null && DetectiveMod.game().isLivingInvestigator(player.getUUID()));
    }

    @Override public void start() {
        repathCooldown = 0;
        route = null;
        targetBlock = null;
        clearSwing(killer.getUUID()); // не тащим удар из прошлой охоты
        // Нож появляется только за секунду до удара (см. tick) и держится
        // секунду после — в погоне MAINHAND пуст.
        killer.sheatheKnife();
        killer.setSprinting(true);
        chase();
    }

    // Охота — непрерывное преследование: обновляем цель каждый тик, как и навигация.
    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        if (target == null) return;
        killer.getLookControl().setLookAt(target, 30.0F, 30.0F);
        // Нож достаём заблаговременно (≈3 блока, ~1 с до контакта) и держим
        // в руке до самого удара. После убийства Goal останавливается, а нож
        // ещё ~1 с висит в руке — его убирает DetectiveMod по таймеру в тике.
        double d2 = killer.distanceToSqr(target);
        long now = killer.level().getGameTime();
        boolean near = target instanceof LivingEntity living
                && (killer.isWithinMeleeAttackRange(living) || d2 <= 4.0);
        if (d2 <= 9.0 || killer.hasKnifeInHand()) killer.drawKnifeForHunt();
        if (near) {
            // Удар — КАЖДЫЙ тик контакта: иначе DetectiveMod видит
            // swungRecently=false и убийство ждёт «своего» тика %20.
            registerContactStrike(killer.getUUID(), now, killer);
        }
        if (--repathCooldown <= 0) chase();
    }

    /** Тик последнего взмаха ножом: DetectiveMod не убирает жизни без удара. */
    private static final java.util.Map<java.util.UUID, Long> LAST_SWING = new java.util.HashMap<>();
    /** Регистрирует контактный удар: метка — каждый тик, анимация — раз в ~1 с. */
    public static void registerContactStrike(java.util.UUID killerId, long tick, NpcHumanEntity killer) {
        LAST_SWING.put(killerId, tick);
        if (tick % 20L == 0L) killer.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
    }
    public static void registerSwing(java.util.UUID killerId, long tick) { LAST_SWING.put(killerId, tick); }
    public static void clearSwing(java.util.UUID killerId) { LAST_SWING.remove(killerId); }
    public static boolean swungRecently(java.util.UUID killerId, long nowTick) {
        Long at = LAST_SWING.get(killerId);
        return at != null && nowTick - at <= 20L;
    }

    @Override public void stop() {
        killer.getNavigation().stop();
        killer.setSprinting(false);
        // Нож НЕ убираем здесь: после убийства он держится ~1 с в руке,
        // затем DetectiveMod убирает его по таймеру killerKnifeHideTick.
        target = null;
        targetBlock = null;
        route = null;
    }

    private boolean isHuntActive() {
        var game = DetectiveMod.game();
        // Раньше здесь было && !npcSpeaking(): пока шла TTS-реплика, Goal
        // останавливалась и сбрасывала маршрут — охотник замирал. Речь не должна
        // мешать погоне.
        return game != null && game.snapshot().phase() == GamePhase.HUNT;
    }

    /** Преследование строго по cell-сетке особняка. */
    private void chase() {
        repathCooldown = REPATH_TICKS;
        if (target == null) return;
        if (!(killer.level() instanceof ServerLevel level)) return;

        BlockPos block = target.blockPosition();
        // Пересчитываем cell-маршрут при смене клетки цели. Ванильный A* больше
        // не используется: createPath(target,1).canReach() давал ложное «дойти
        // можно» для узла за углом, из-за чего убийца упирался в стену.
        if (route == null || !block.equals(targetBlock)) {
            targetBlock = block;
            route = MansionPathfinder.plan(killer, block, level);
            if (!route.reachable()) return; // не подменяем частичным путём
        }
        route = MansionPathfinder.consumeWaypoint(killer, route, HUNT_SPEED);
        MansionPathfinder.navigate(killer, route, HUNT_SPEED);
    }

}
