package ru.detective.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.detective.network.DetectivePayloads;

/**
 * Временный экран адресного чата. Специально не наследует ванильный
 * ChatScreen: тот перехватывает мышь (отправка/закрытие) и может отправлять
 * обычный чат игрока, пока открыт диалог с NPC.
 */
public final class NpcChatScreen extends Screen {
    private final String npcId;
    private final String npcName;
    private EditBox input;

    public NpcChatScreen(String npcId, String npcName) {
        super(Component.literal("Сообщение для " + npcName));
        this.npcId = npcId;
        this.npcName = npcName;
    }

    @Override protected void init() {
        input = new EditBox(font, width / 2 - 150, height / 2 + 8, 300, 20,
                Component.literal("Сообщение"));
        input.setMaxLength(2000);
        input.setValue(npcName + ", ");
        input.setCursorPosition(input.getValue().length());
        input.setHighlightPos(input.getCursorPosition());
        addRenderableWidget(input);
        setInitialFocus(input);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0x90000000);
        g.fill(width / 2 - 170, height / 2 - 55, width / 2 + 170, height / 2 + 58, 0xE0101218);
        g.centeredText(font, "Сообщение для " + npcName, width / 2, height / 2 - 42, 0xFFFFD580);
        g.centeredText(font, "Enter — отправить, Esc — закрыть", width / 2, height / 2 + 38, 0xFFB9C7D0);
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    private void sendMessage() {
        String value = input == null ? "" : input.getValue().strip();
        String prefix = npcName + ",";
        if (value.regionMatches(true, 0, prefix, 0, prefix.length()))
            value = value.substring(prefix.length()).strip();
        if (value.isBlank()) return;
        ClientPlayNetworking.send(new DetectivePayloads.AskNpc(npcId, value));
        onClose();
    }

    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (input != null && input.keyPressed(event)) return true;
        if (event.isConfirmation()) {
            sendMessage();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean isPauseScreen() { return false; }
}
