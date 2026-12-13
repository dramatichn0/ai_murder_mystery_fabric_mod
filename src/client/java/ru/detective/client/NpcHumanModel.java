package ru.detective.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import ru.detective.DetectiveMod;

/**
 * Гуманоидная модель NPC на основе ванильного меша игрока (скин 64x64).
 * Рендер с entityTranslucent, чтобы второй слой стандартного скина
 * (шляпа, куртка, рукава, штаны) отображался поверх базового слоя.
 */
public final class NpcHumanModel extends HumanoidModel<NpcHumanRenderState> {
    private final ModelPart jacket;
    private final ModelPart leftSleeve;
    private final ModelPart rightSleeve;
    private final ModelPart leftPants;
    private final ModelPart rightPants;

    public NpcHumanModel(ModelPart root) {
        super(root, RenderTypes::entityTranslucent);
        ModelPart body = root.getChild("body");
        ModelPart leftArm = root.getChild("left_arm");
        ModelPart rightArm = root.getChild("right_arm");
        ModelPart leftLeg = root.getChild("left_leg");
        ModelPart rightLeg = root.getChild("right_leg");
        this.jacket = child(body, "jacket");
        this.leftSleeve = child(leftArm, "left_sleeve");
        this.rightSleeve = child(rightArm, "right_sleeve");
        this.leftPants = child(leftLeg, "left_pants");
        this.rightPants = child(rightLeg, "right_pants");
        if (jacket == null || leftSleeve == null || rightSleeve == null || leftPants == null || rightPants == null) {
            DetectiveMod.LOGGER.warn("Слой-запчасти модель игрока не найдены; слои скина могут не отображаться");
        }
    }

    private static ModelPart child(ModelPart parent, String name) {
        return parent != null && parent.hasChild(name) ? parent.getChild(name) : null;
    }

    @Override public void setupAnim(NpcHumanRenderState state) {
        super.setupAnim(state);
        // Второй слой скина для NPC-скинов включён всегда.
        this.hat.visible = true;
        if (jacket != null) jacket.visible = true;
        if (leftSleeve != null) leftSleeve.visible = true;
        if (rightSleeve != null) rightSleeve.visible = true;
        if (leftPants != null) leftPants.visible = true;
        if (rightPants != null) rightPants.visible = true;
    }
}
