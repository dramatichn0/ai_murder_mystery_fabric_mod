package ru.detective.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.ChatFormatting;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import ru.detective.runtime.NpcHumanEntity;

/** Рендер NPC-сущностей со скинами профилей. Труп рисуется отдельной моделью npc_died.json. */
public final class NpcHumanRenderer extends HumanoidMobRenderer<NpcHumanEntity, NpcHumanRenderState, HumanoidModel<NpcHumanRenderState>> {
    private final NpcDiedModel deadModel;

    public NpcHumanRenderer(EntityRendererProvider.Context context) {
        super(context, new NpcHumanModel(context.bakeLayer(ModelLayers.PLAYER)), 0.5f);
        this.deadModel = new NpcDiedModel(context.bakeLayer(NpcDiedModel.LAYER_LOCATION));
    }

    @Override public NpcHumanRenderState createRenderState() { return new NpcHumanRenderState(); }

    @Override public Identifier getTextureLocation(NpcHumanRenderState state) {
        // Скин убитого NPC берётся из того же профиля — текстура «накидывается» автоматически.
        return NpcSkinLibrary.textureFor(state.profileId);
    }

    @Override public net.minecraft.client.model.HumanoidModel<NpcHumanRenderState> getModel() {
        // living-модель берётся через getModel() в submit/setupAnim/layers — подменяем
        // централизованно, чтобы все три пути видели модель трупа, а не только submit().
        return deadPoseRender ? deadModel : super.getModel();
    }

    private boolean deadPoseRender;

    @Override public void extractRenderState(NpcHumanEntity entity, NpcHumanRenderState state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        state.profileId = entity.profileId();
        state.entityUuid = entity.getUUID();
        state.deadPose = entity.isDeadPose();
        deadPoseRender = state.deadPose;
        if (state.deadPose) {
            // У лежащего NAME_TAG остаётся на высоте standing-сущности (1.8),
            // поэтому имя висит в воздухе над телом. Переносим точку к голове
            // лежащей модели: submitNameTag добавит свои +0.5 по Y, а статус
            // в submitStatus() подхватит тот же attachment и ляжет выше имени.
            state.nameTagAttachment = new Vec3(0.0, 0.30, 0.80);
        }
    }

    @Override public void submit(NpcHumanRenderState state, PoseStack poseStack, SubmitNodeCollector collector,
                                 CameraRenderState cameraState) {
        deadPoseRender = state.deadPose;
        super.submit(state, poseStack, collector, cameraState);
        submitStatus(state, poseStack, collector, cameraState);
    }

    /**
     * Статус-реплика над головой рисуется тем же ванильным путём, что и имя.
     *
     * Раньше текст рисовался в RenderLayer внутри уже трансформированной
     * model-позы LivingEntityRenderer (setupRotations, scale(-1,-1,1),
     * translate(0,-1.501,0)). Дополнительные mulPose(camera.rotation()) и
     * scale(...,-SCALE,...) давали перевёрнутый текст под полом.
     *
     * Здесь позиция уже приведена к координатам сущности, а submitNameTag сам
     * корректно поворачивает текст к камере (cameraState.orientation),
     * масштабирует и рисует фон — как ванильная табличка имени.
     */
    private static void submitStatus(NpcHumanRenderState state, PoseStack pose,
                                     SubmitNodeCollector collector, CameraRenderState cameraState) {
        var phase = DetectiveClientState.phase();
        if (phase != null && "hunt".equals(phase.phase())) return;
        if (state.entityUuid == null) return;
        var npcState = DetectiveClientState.npcState(state.entityUuid);
        if (npcState == null) return;
        String status = npcState.text();
        if (status == null || status.isBlank()) return;

        Vec3 base = state.nameTagAttachment != null
                ? state.nameTagAttachment
                : new Vec3(0.0, state.boundingBoxHeight, 0.0);
        // submitNameTag прибавляет +0.5 к y; поднимаем статус ещё на 0.35,
        // чтобы он оказался над ванильным именем той же сущности.
        Vec3 above = new Vec3(base.x, base.y + 0.35, base.z);
        collector.submitNameTag(pose, above, 0,
                Component.literal(status).withStyle(Style.EMPTY.withColor(ChatFormatting.GRAY)),
                !state.isDiscrete, state.lightCoords, state.distanceToCameraSq, cameraState);
    }
}
