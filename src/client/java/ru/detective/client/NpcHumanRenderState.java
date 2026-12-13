package ru.detective.client;

import net.minecraft.client.renderer.entity.state.HumanoidRenderState;

/** Клиентское render state гуманоидных NPC; хранит id профиля для выбора скина. */
public class NpcHumanRenderState extends HumanoidRenderState {
    public String profileId = "";
    public java.util.UUID entityUuid = null;
    public boolean deadPose;
}
