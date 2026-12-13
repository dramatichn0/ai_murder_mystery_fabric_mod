package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import ru.detective.DetectiveMod;
import ru.detective.core.casefile.MansionRoom;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Координатор встреч: ведёт пары NPC в одну комнату на разные зарезервированные
 * точки. Это одновременно решает две проблемы: NPC действительно меняют
 * комнаты и гарантированно сближаются, но не занимают одну и ту же клетку.
 */
public final class NpcMeetingScheduler {
    private static final int ARRIVAL_DISTANCE_SQR = 3 * 3;
    private static final int MEETING_TIMEOUT_TICKS = 20 * 20;
    private static final int PAUSE_TICKS = 20;
    private static final int MAX_SLOT_CANDIDATES = 80;

    private Meeting active;
    private long nextPairTick = Long.MIN_VALUE;

    private record Meeting(NpcHumanEntity first, NpcHumanEntity second, long expireTick) { }

    /** Вызывается каждый серверный тик; принимающее решение ядро работает только в INVESTIGATION. */
    public void tick(ServerLevel level, List<NpcHumanEntity> spawned, boolean investigation) {
        if (!investigation) {
            cancel();
            return;
        }
        long tick = level.getGameTime();
        if (active != null) {
            boolean alive = active.first().isAlive() && active.second().isAlive()
                    && !active.first().isDeadPose() && !active.second().isDeadPose();
            boolean arrived = alive && active.first().distanceToSqr(active.second()) <= ARRIVAL_DISTANCE_SQR;
            if (!alive || tick >= active.expireTick()) {
                cancel();
                nextPairTick = tick + PAUSE_TICKS;
            } else if (arrived) {
                DetectiveMod.completeNpcMeeting(active.first(), active.second());
                cancel();
                nextPairTick = tick + PAUSE_TICKS;
            }
            return;
        }
        if (tick >= nextPairTick) startNextPair(level, spawned, tick);
    }

    /** Полный сброс планировщика при смене фазы: активная пара и таймеры. */
    public void reset() {
        cancel();
        nextPairTick = Long.MIN_VALUE;
    }

    /** Сбрасывает назначение, не трогая навигацию: её остановит сам гол в stop(). */
    public void cancel() {
        if (active != null) {
            active.first().clearDateAssignment();
            active.second().clearDateAssignment();
            active = null;
        }
    }

    private void startNextPair(ServerLevel level, List<NpcHumanEntity> spawned, long tick) {
        List<NpcHumanEntity> shuffled = new ArrayList<>(spawned.stream()
                .filter(npc -> npc.isAlive() && !npc.isDeadPose() && !npc.hasDateAssignment())
                .toList());
        Collections.shuffle(shuffled, java.util.concurrent.ThreadLocalRandom.current());
        for (int i = 0; i < shuffled.size() && active == null; i++) {
            for (int j = i + 1; j < shuffled.size(); j++) {
                NpcHumanEntity first = shuffled.get(i);
                NpcHumanEntity second = shuffled.get(j);
                List<BlockPos> slots = freeSlots(level, first, second);
                if (slots.size() < 2) continue;
                first.assignDate(slots.get(0));
                second.assignDate(slots.get(1));
                active = new Meeting(first, second, tick + MEETING_TIMEOUT_TICKS);
                break;
            }
        }
        if (active == null) nextPairTick = tick + PAUSE_TICKS;
    }

    /** Две точки в одной комнате на расстоянии 2–4 блока, свободные от блоков и других NPC. */
    private List<BlockPos> freeSlots(ServerLevel level, NpcHumanEntity first, NpcHumanEntity second) {
        List<MansionRoom> rooms = new ArrayList<>(MansionRoom.all());
        Collections.shuffle(rooms, java.util.concurrent.ThreadLocalRandom.current());
        for (MansionRoom room : rooms) {
            if (!level.hasChunkAt(new BlockPos(room.centerX(), room.centerY(), room.centerZ()))) continue;
            List<BlockPos> candidates = new ArrayList<>();
            for (int x = room.minX() + 1; x < room.maxX(); x++) {
                for (int z = room.minZ() + 1; z < room.maxZ(); z++) {
                    for (int y = room.minBlockY(); y <= room.maxBlockY(); y++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (MansionNavigation.isClearStandPosition(pos, level)) candidates.add(pos);
                    }
                }
            }
            Collections.shuffle(candidates, java.util.concurrent.ThreadLocalRandom.current());
            int limit = Math.min(candidates.size(), MAX_SLOT_CANDIDATES);
            for (int i = 0; i < limit; i++) {
                BlockPos a = candidates.get(i);
                for (int j = i + 1; j < limit; j++) {
                    BlockPos b = candidates.get(j);
                    int dist = Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ());
                    if (dist < 2 || dist > 4 || a.getY() != b.getY()) continue;
                    if (occupied(level, a, first, second) || occupied(level, b, first, second)) continue;
                    return List.of(a, b);
                }
            }
        }
        return List.of();
    }

    private static boolean occupied(ServerLevel level, BlockPos pos, NpcHumanEntity first, NpcHumanEntity second) {
        if (Math.abs(pos.getX() - first.getX()) < 1 && Math.abs(pos.getZ() - first.getZ()) < 1) return true;
        if (Math.abs(pos.getX() - second.getX()) < 1 && Math.abs(pos.getZ() - second.getZ()) < 1) return true;
        return !level.getEntitiesOfClass(NpcHumanEntity.class,
                new net.minecraft.world.phys.AABB(pos.getX() - 1, pos.getY(), pos.getZ() - 1,
                        pos.getX() + 2, pos.getY() + 2, pos.getZ() + 2),
                other -> other != first && other != second && other.isAlive()).isEmpty();
    }
}
