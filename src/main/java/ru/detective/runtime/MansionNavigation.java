package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import ru.detective.core.casefile.MansionRoom;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Границы карты и дешёвые проверки блоков для NPC особняка. */
public final class MansionNavigation {
    private MansionNavigation() { }

    public static boolean isInsideMansion(double x, double y, double z) {
        return MansionRoom.at(x, y, z).isPresent();
    }

    public static boolean isClearStandPosition(BlockPos feet, ServerLevel level) {
        return isInsideMansion(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5)
                && hasBodyClearance(feet, level)
                && !level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty()
                && level.getFluidState(feet).isEmpty();
    }

    /**
     * Проверяет, что ванильный A* реально может довести NPC до точки.
     * Используется перед назначением слота, чтобы не прибегать к телепорту.
     */
    public static boolean isReachableStandPosition(net.minecraft.world.entity.Mob mob, BlockPos feet) {
        if (!isClearStandPosition(feet, (ServerLevel) mob.level())) return false;
        // Не используем ванильный A*: у CLIMBABLE (лиан) он возвращает malus и
        // отбрасывает маршрут. Cell-сетка запечена без блок-типов лиан/ковров.
        return MansionCellPath.find(cellOf(mob.blockPosition().below()), cellOf(feet.below())).reachable();
    }

    private static MansionGrid.Cell cellOf(BlockPos support) {
        return new MansionGrid.Cell(support.getX(), support.getY(), support.getZ());
    }

    /**
     * Ближайшая к NPC проходимая и достижимая точка в комнате.
     * Перебирает кандидатов, а не берёт первый попавшийся — это резко
     * снижает число ситуаций, когда NPC «не может дойти» и его телепортируют.
     */
    public static Optional<BlockPos> nearestReachableStand(net.minecraft.world.entity.Mob mob,
                                                            MansionRoom room, ServerLevel level) {
        List<BlockPos> candidates = new ArrayList<>();
        for (int x = room.minX() + 1; x < room.maxX(); x++) {
            for (int z = room.minZ() + 1; z < room.maxZ(); z++) {
                for (int y = room.minBlockY(); y <= room.maxBlockY(); y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (isClearStandPosition(pos, level)) candidates.add(pos);
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(pos -> pos.distSqr(mob.blockPosition())));
        for (BlockPos pos : candidates)
            if (MansionCellPath.find(cellOf(mob.blockPosition().below()), cellOf(pos.below())).reachable())
                return Optional.of(pos);
        return Optional.empty();
    }

    /**
     * True, когда настоящий твёрдый блок прерывает взгляд. Ковры и лианы не
     * считаются преградой: боты протискиваются сквозь них, поэтому луч
     * перескакивает через такой тонкий коллайдер и проверяет отрезок дальше.
     */
    public static boolean hasClearView(Entity observer, Entity target) {
        if (observer.level() != target.level()) return false;
        var level = (net.minecraft.server.level.ServerLevel) observer.level();
        Vec3 from = observer.getEyePosition();
        Vec3 to = target.getEyePosition();
        Vec3 dir = to.subtract(from).normalize();
        for (int i = 0; i < 8; i++) {
            var hit = level.clip(new net.minecraft.world.level.ClipContext(from, to,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, observer));
            if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return true;
            BlockPos pos = hit.getBlockPos();
            if (!isIgnorableDecoration(level.getBlockState(pos), level, pos)) return false;
            // Микро-шаг вперёд, чтобы не застрять в том же тонком коллайдере.
            from = hit.getLocation().add(dir.scale(0.125));
        }
        return false;
    }

    /**
     * Ковры, лианы и прочие тонкие декоративные блоки не должны блокировать
     * stand-позицию: у них есть коллайзор, но по нему нельзя «уперться».
     * Игнорируем их по тегам и по слишком тонкой по Y форме.
     */
    public static boolean isIgnorableDecoration(net.minecraft.world.level.block.state.BlockState state,
                                                  ServerLevel level, BlockPos pos) {
        if (state.is(net.minecraft.tags.BlockTags.WOOL_CARPETS)
                || state.is(net.minecraft.tags.BlockTags.CLIMBABLE)
                || state.is(net.minecraft.tags.BlockTags.CAVE_VINES)) return true;
        var shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) return true;
        // Тонкая «почти плоская» форма (ковры не из шерсти, сено, пластины).
        return shape.max(net.minecraft.core.Direction.Axis.Y)
                - shape.min(net.minecraft.core.Direction.Axis.Y) <= 0.1;
    }

    private static boolean hasBodyClearance(BlockPos feet, ServerLevel level) {
        if (!level.hasChunkAt(feet) || !level.hasChunkAt(feet.above())) return false;
        // Опора под ногами: твёрдый блок, либо ковёр/лиана, под которой тоже твёрдый блок.
        // Ковёр сам по себе не опора — иначе NPC встанет «на ковре в воздухе».
        BlockPos support = feet.below();
        var supportState = level.getBlockState(support);
        if (isIgnorableDecoration(supportState, level, support)) {
            support = support.below();
            supportState = level.getBlockState(support);
        }
        if (supportState.getCollisionShape(level, support).isEmpty()) return false;
        return isIgnorableDecoration(level.getBlockState(feet), level, feet)
                && isIgnorableDecoration(level.getBlockState(feet.above()), level, feet.above());
    }
}
