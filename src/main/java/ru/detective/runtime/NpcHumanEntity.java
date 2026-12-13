package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import ru.detective.DetectiveMod;
import ru.detective.DetectiveItems;

/** Гуманоидный NPC; на клиенте рендерится моделью игрока со скином профиля. */
public class NpcHumanEntity extends PathfinderMob {
    private long relationshipDisplayUntil;
    private long corpseDisplayUntil;
    /** Точка встречи, зарезервированная планировщиком; null, если NPC свободен. */
    private BlockPos dateDestination;
    private static final ResourceKey<EntityType<?>> TYPE_KEY =
            ResourceKey.create(Registries.ENTITY_TYPE, DetectiveMod.id("npc_human"));
    public static final EntityType<NpcHumanEntity> TYPE = Registry.register(BuiltInRegistries.ENTITY_TYPE,
            TYPE_KEY, EntityType.Builder.<NpcHumanEntity>of(NpcHumanEntity::new, MobCategory.CREATURE)
                    .sized(0.6f, 1.8f).eyeHeight(1.62f).clientTrackingRange(16).build(TYPE_KEY));

    private static final EntityDataAccessor<String> DATA_PROFILE_ID =
            SynchedEntityData.defineId(NpcHumanEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> DATA_DEAD_POSE =
            SynchedEntityData.defineId(NpcHumanEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DATA_CORPSE_FOUND =
            SynchedEntityData.defineId(NpcHumanEntity.class, EntityDataSerializers.BOOLEAN);

    public NpcHumanEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        // Двери проходимы, иначе ванильный A* считает их BLOCKED и почти все
        // межкомнатные маршруты становятся недостижимыми.
        getNavigation().setCanOpenDoors(true);
        // Умеренный множитель visited-нод: 8.0 делал каждый пересчёт A* очень
        // дорогим при частых репатах (сбор/разбег), из-за чего движок не успевал
        // обновлять speedModifier и боты ползли. 4.0 достаточно для лестниц.
        getNavigation().setMaxVisitedNodesMultiplier(4.0F);
        // Осмысленное поведение в простое: ходит на встречи, смотрит на следователей.
        this.goalSelector.addGoal(1, new net.minecraft.world.entity.ai.goal.FloatGoal(this));
        // Сбор в зал и разбегание в конце голосования — наивысший приоритет.
        this.goalSelector.addGoal(0, new GatherMeetingGoal(this));
        this.goalSelector.addGoal(0, new FleeRoomsGoal(this));
        this.goalSelector.addGoal(0, new KillerEscapeGoal(this));
        this.goalSelector.addGoal(0, new ExileBedroomGoal(this));
        this.goalSelector.addGoal(2, new KillerHuntGoal(this));
        // Приоритет 3: обычные NPC идут к трупу и кричат, но убийца продолжает охоту.
        this.goalSelector.addGoal(3, new CorpseReactionGoal(this));
        this.goalSelector.addGoal(4, new NpcDateGoal(this));
        this.goalSelector.addGoal(5, new net.minecraft.world.entity.ai.goal.LookAtPlayerGoal(this,
                net.minecraft.world.entity.player.Player.class, 8.0F));
        this.goalSelector.addGoal(6, new net.minecraft.world.entity.ai.goal.RandomLookAroundGoal(this));
    }

    /**
     * Своя навигация с запретом срезания углов: NPC идёт строго по cell-сетке
     * (см. MansionNavigationController). Обычные двери/ A* продолжают работать.
     */
    @Override
    protected net.minecraft.world.entity.ai.navigation.PathNavigation createNavigation(Level level) {
        return new MansionNavigationController(this, level);
    }

    /** id профиля выбирает файл скина на клиенте; синхронизирован, чтобы любой наблюдатель мог его разрешить. */
    public String profileId() { return entityData.get(DATA_PROFILE_ID); }
    public void setProfileId(String id) { entityData.set(DATA_PROFILE_ID, id == null ? "" : id); }
    public boolean isDeadPose() { return entityData.get(DATA_DEAD_POSE); }
    public void setDeadPose(boolean dead) { entityData.set(DATA_DEAD_POSE, dead); }
    public boolean isCorpseFound() { return entityData.get(DATA_CORPSE_FOUND); }
    public void setCorpseFound(boolean found) { entityData.set(DATA_CORPSE_FOUND, found); }

    /** Назначает уникальную точку свидания; вызывается только планировщиком на серверном потоке. */
    public void assignDate(BlockPos destination) { this.dateDestination = destination; }
    public boolean hasDateAssignment() { return dateDestination != null; }
    public BlockPos dateDestination() { return dateDestination; }
    public void clearDateAssignment() { this.dateDestination = null; }

    /** Показывает нож в MAINHAND. Вызывается только на время самого удара. */
    public void drawKnifeForHunt() {
        setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                new net.minecraft.world.item.ItemStack(DetectiveItems.KITCHEN_KNIFE));
    }

    /** Прячет нож: пустая MAINHAND. Синхронизируется ванильным entity-data. */
    public void sheatheKnife() {
        setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, net.minecraft.world.item.ItemStack.EMPTY);
    }

    public boolean hasKnifeInHand() {
        return !getItemBySlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND).isEmpty();
    }

    /** Статус показывается текстовым слоем; здесь только таймер для возврата к обычному имени. */
    public void showRelationshipOutcome() {
        relationshipDisplayUntil = level().getGameTime() + 20 * 5L;
    }

    public void tickRelationshipDisplay() {
        if (relationshipDisplayUntil != 0 && level().getGameTime() >= relationshipDisplayUntil) {
            relationshipDisplayUntil = 0;
            DetectiveMod.broadcastNpcStatus(this, "idle", "", Long.MAX_VALUE);
        }
    }

    /** Статус «нашёл труп!» показывается текстовым слоем; здесь только таймер возврата. */
    public void showCorpseFound() {
        corpseDisplayUntil = level().getGameTime() + 20 * 5L;
    }

    public void tickCorpseDisplay() {
        if (corpseDisplayUntil != 0 && level().getGameTime() >= corpseDisplayUntil) {
            corpseDisplayUntil = 0;
            DetectiveMod.broadcastNpcStatus(this, "idle", "", Long.MAX_VALUE);
        }
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_PROFILE_ID, "");
        builder.define(DATA_DEAD_POSE, false);
        builder.define(DATA_CORPSE_FOUND, false);
    }

    @Override protected void addAdditionalSaveData(net.minecraft.world.level.storage.ValueOutput output) {
        super.addAdditionalSaveData(output);
        output.putString("DetectiveProfileId", profileId());
    }

    @Override protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
        super.readAdditionalSaveData(input);
        setProfileId(input.getStringOr("DetectiveProfileId", ""));
    }

    @Override public boolean removeWhenFarAway(double distance) { return false; }

    @Override public boolean shouldShowName() {
        // Имя должно быть видно всегда, а не только при наведении/по флагам.
        // Ранее базовая логика demanding isCustomNameVisible() заставляла
        // имя появляться только при наведении на NPC.
        return !DetectiveMod.isChaseActive();
    }

    public static void registerAttributes() {
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry
                .register(TYPE, net.minecraft.world.entity.Mob.createMobAttributes()
                        .add(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED, 0.28));
    }
}
