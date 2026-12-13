package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import ru.detective.core.npc.NpcProfile;
import ru.detective.core.casefile.MansionRoom;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Спавнит гуманоидных NPC в размеченных комнатах особняка. */
public final class NpcSpawner {
    public static final String TAG_PREFIX = "detective:npc:";
    private static final Map<UUID, NpcProfile> PROFILES = new LinkedHashMap<>();
    private static final Map<UUID, Boolean> KILLERS = new LinkedHashMap<>();
    private static final Map<String, UUID> IDS = new LinkedHashMap<>();

    public NpcProfile profile(UUID entityId) { return PROFILES.get(entityId); }
    public UUID entityId(String profileId) { return IDS.get(profileId); }
    public boolean isKiller(UUID entityId) { return KILLERS.getOrDefault(entityId, false); }
    public void clear() { PROFILES.clear(); KILLERS.clear(); IDS.clear(); }

    public List<NpcHumanEntity> spawn(ServerLevel level, List<ServerPlayer> investigators, List<NpcProfile> profiles,
                                      String killerProfileId) {
        if (investigators.isEmpty()) throw new IllegalStateException("Нужен хотя бы один игрок рядом с ареной для размещения NPC");
        List<NpcHumanEntity> result = new ArrayList<>();
        // Один seed на раунд: точки спавна перемешиваются между партиями, но остаются
        // детерминированными внутри одной партии.
        int seed = java.util.concurrent.ThreadLocalRandom.current().nextInt();
        for (int i = 0; i < profiles.size(); i++) {
            NpcProfile profile = profiles.get(i);
            BlockPos spot = findMansionSpot(level, i, seed);
            if (spot == null) throw new IllegalStateException("Не найдена свободная точка в размеченных комнатах особняка для " + profile.id());
            NpcHumanEntity npc = NpcHumanEntity.TYPE.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            if (npc == null) throw new IllegalStateException("Не удалось создать NPC для " + profile.id());
            npc.setPos(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
            npc.setYRot(i * 360.0f / profiles.size());
            npc.setXRot(0);
            npc.setHomeTo(spot, 128);
            npc.setCustomName(Component.literal(profile.name()));
            // Имя должно отображаться всегда (проверено: раньше было только
            // при наведении). Статус рисуется отдельно в NpcHumanRenderer.
            npc.setCustomNameVisible(true);
            npc.setInvulnerable(true);
            npc.setProfileId(profile.id());
            npc.addTag(TAG_PREFIX + profile.id());
            PROFILES.put(npc.getUUID(), profile);
            KILLERS.put(npc.getUUID(), profile.id().equals(killerProfileId));
            IDS.put(profile.id(), npc.getUUID());
            if (!level.addFreshEntity(npc)) throw new IllegalStateException("Мир отказался добавить NPC " + profile.id());
            result.add(npc);
        }
        return List.copyOf(result);
    }

    private BlockPos findMansionSpot(ServerLevel level, int index, int seed) {
        // Первичный спавн — на первом этаже и в спальнях/коридорах верхнего этажа.
        // Широкие границы главного зала захватывают и зону люстры на втором этаже,
        // которая не является безопасной точкой спавна.
        List<MansionRoom> candidates = MansionRoom.all().stream()
                .filter(room -> !room.id().equals("garden")
                        && !room.id().startsWith("stair")
                        && !room.id().equals("upper_landing")
                        && !room.id().equals("great_hall"))
                .toList();
        List<MansionRoom> bedrooms = candidates.stream()
                .filter(room -> room.id().contains("bedroom") || room.id().equals("owner_office"))
                .toList();
        List<MansionRoom> groundFloor = candidates.stream()
                .filter(room -> room.minY() <= 1 && room.maxY() <= 1)
                .toList();
        // Большинство NPC стартуют наверху, в зонах спален; остальных
        // распределяем по комнатам первого этажа, а не по залу с люстрой.
        List<MansionRoom> spawnOrder = new ArrayList<>(bedrooms);
        spawnOrder.addAll(groundFloor);
        if (spawnOrder.isEmpty()) spawnOrder.addAll(candidates);
        java.util.Collections.shuffle(spawnOrder, new java.util.Random(seed));
        for (int offset = 0; offset < candidates.size(); offset++) {
            MansionRoom room = spawnOrder.get((index + offset) % spawnOrder.size());
            int width = room.maxX() - room.minX() + 1;
            int depth = room.maxZ() - room.minZ() + 1;
            for (int attempt = 0; attempt < 24; attempt++) {
                int x = room.minX() + Math.floorMod(index * 7 + attempt * 3 + seed, width);
                int z = room.minZ() + Math.floorMod(index * 5 + attempt * 7 - seed, depth);
                for (int y = room.minBlockY(); y <= room.maxBlockY(); y++) {
                    BlockPos feet = new BlockPos(x, y, z);
                    if (MansionNavigation.isClearStandPosition(feet, level) && room.contains(x, y, z)) return feet;
                }
            }
        }
        return null;
    }

}
