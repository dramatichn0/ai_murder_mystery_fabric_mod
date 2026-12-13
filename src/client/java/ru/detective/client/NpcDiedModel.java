// Модель трупа NPC (сгенерирована из JSON-описателя).
package ru.detective.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;

public final class NpcDiedModel extends HumanoidModel<NpcHumanRenderState> {
    public static final ModelLayerLocation LAYER_LOCATION =
            new ModelLayerLocation(Identifier.fromNamespaceAndPath("detective", "npc_died"), "main");

    private static final CubeDeformation OUTER = new CubeDeformation(0.25F);

    public NpcDiedModel(ModelPart root) {
        super(root, RenderTypes::entityTranslucent);
    }

    // Поза запечена в меше — не даём HumanoidModel её перезаписать.
    @Override public void setupAnim(NpcHumanRenderState state) { }

    public static LayerDefinition createBodyLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();

        // [0] Head: origin (8, -0.5, 19.5), rot 104.65993/3.21132/-12.08681 deg
        PartDefinition head = root.addOrReplaceChild("head", CubeListBuilder.create()
                .texOffs(8, 8).addBox(-4F, -4F, -4F, 8F, 8F, 8F),
                PartPose.offsetAndRotation(0F, -12.5F, 11.5F, 1.82666F, 0.056048F, -0.210955F));

        // [1] Hat Layer: origin (8, 0, 20), rot 105/0/0 deg
        // HumanoidModel ищет hat через head.getChild("hat"), поэтому слой должен
        // быть ребёнком head, а не root. Поза задана относительно head:
        // (0, -12, 12) - (0, -12.5, 11.5) = (0, 0.5, 0.5).
        PartDefinition hat = head.addOrReplaceChild("hat", CubeListBuilder.create()
                .texOffs(40, 8).addBox(-4.5F, -5F, -4.5F, 9F, 9F, 9F, OUTER),
                PartPose.offsetAndRotation(0F, 0.5F, 0.5F,
                        0.005935F, -0.056048F, 0.210955F));

        // [2] Body: origin (8, 0, -8), rot 90/0/0 deg
        PartDefinition body = root.addOrReplaceChild("body", CubeListBuilder.create()
                .texOffs(20, 20).addBox(-4F, 12F, -2F, 8F, 12F, 4F),
                PartPose.offsetAndRotation(0F, -12F, -16F, 1.570796F, 0F, 0F));

        // [3] Body Layer: origin (8, 0, -8), rot 90/0/0 deg
        PartDefinition jacket = root.addOrReplaceChild("jacket", CubeListBuilder.create()
                .texOffs(20, 36).addBox(-4.25F, 11.75F, -2.25F, 8.5F, 12.5F, 4.5F, OUTER),
                PartPose.offsetAndRotation(0F, -12F, -16F, 1.570796F, 0F, 0F));

        // [4] Right Arm: origin (14, 0, 14), rot 87.16587/-20.83089/-12.18084 deg
        PartDefinition right_arm = root.addOrReplaceChild("right_arm", CubeListBuilder.create()
                .texOffs(44, 20).addBox(-2F, -10F, -2F, 4F, 12F, 4F),
                PartPose.offsetAndRotation(6F, -12F, 6F, 1.521331F, -0.363568F, -0.212596F));

        // [5] Right Arm Layer: origin (14, 0, 14), rot 87.16587/-20.83089/-12.18084 deg
        PartDefinition right_sleeve = root.addOrReplaceChild("right_sleeve", CubeListBuilder.create()
                .texOffs(44, 36).addBox(-2.25F, -10.25F, -2.25F, 4.5F, 12.5F, 4.5F, OUTER),
                PartPose.offsetAndRotation(6F, -12F, 6F, 1.521331F, -0.363568F, -0.212596F));

        // [6] Left Arm: origin (2, 0, 14), rot 82.5/20/0 deg
        PartDefinition left_arm = root.addOrReplaceChild("left_arm", CubeListBuilder.create()
                .texOffs(36, 52).addBox(-2F, -10F, -2F, 4F, 12F, 4F),
                PartPose.offsetAndRotation(-6F, -12F, 6F, 1.439897F, 0.349066F, 0F));

        // [7] Left Arm Layer: origin (2, 0, 14), rot 90/0/0 deg
        PartDefinition left_sleeve = root.addOrReplaceChild("left_sleeve", CubeListBuilder.create()
                .texOffs(52, 52).addBox(-2.25F, -10.25F, -2.25F, 4.5F, 12.5F, 4.5F, OUTER),
                PartPose.offsetAndRotation(-6F, -12F, 6F, 1.570796F, 0F, 0F));

        // [8] Right Leg: origin (10, 0, 2), rot 90/-10/0 deg
        PartDefinition right_leg = root.addOrReplaceChild("right_leg", CubeListBuilder.create()
                .texOffs(4, 20).addBox(-2.1F, -10F, -2F, 4F, 12F, 4F),
                PartPose.offsetAndRotation(2F, -12F, -6F, 1.570796F, -0.174533F, 0F));

        // [9] Right Leg Layer: origin (10, 0, 2), rot 90/-10/0 deg
        PartDefinition right_pants = root.addOrReplaceChild("right_pants", CubeListBuilder.create()
                .texOffs(4, 36).addBox(-2.35F, -10.25F, -2.25F, 4.5F, 12.5F, 4.5F, OUTER),
                PartPose.offsetAndRotation(2F, -12F, -6F, 1.570796F, -0.174533F, 0F));

        // [10] Left Leg: origin (6, 0, 2), rot 90/5/0 deg
        PartDefinition left_leg = root.addOrReplaceChild("left_leg", CubeListBuilder.create()
                .texOffs(20, 52).addBox(-1.9F, -10F, -2F, 4F, 12F, 4F),
                PartPose.offsetAndRotation(-2F, -12F, -6F, 1.570796F, 0.087266F, 0F));

        // [11] Left Leg Layer: origin (6, 0, 2), rot 90/5/0 deg
        PartDefinition left_pants = root.addOrReplaceChild("left_pants", CubeListBuilder.create()
                .texOffs(4, 52).addBox(-2.15F, -10.25F, -2.25F, 4.5F, 12.5F, 4.5F, OUTER),
                PartPose.offsetAndRotation(-2F, -12F, -6F, 1.570796F, 0.087266F, 0F));
        return LayerDefinition.create(mesh, 64, 64);
    }
}
