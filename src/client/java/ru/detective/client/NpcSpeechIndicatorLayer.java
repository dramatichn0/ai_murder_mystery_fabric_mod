package ru.detective.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;

/**
 * Раньше этот слой рисовал имя и статус вручную, внутри уже повёрнутой
 * model-позы LivingEntityRenderer. В 26.1.2 это давало перевёрнутый текст
 * под полом. Теперь имя рисует ванильный путь (setCustomNameVisible(true)),
 * а статус — {@link NpcHumanRenderer#submit}. Слой оставлен как точка
 * регистрации, но сам ничего не рисует.
 */
public final class NpcSpeechIndicatorLayer extends RenderLayer<NpcHumanRenderState, EntityModel<NpcHumanRenderState>> {
    public NpcSpeechIndicatorLayer(RenderLayerParent<NpcHumanRenderState, EntityModel<NpcHumanRenderState>> parent) {
        super(parent);
    }

    @Override public void submit(PoseStack pose, SubmitNodeCollector collector, int light,
                                 NpcHumanRenderState state, float limbSwing, float limbSwingAmount) {
        // Намеренно пусто: вся текстовая индикация перенесена в NpcHumanRenderer.
    }
}
