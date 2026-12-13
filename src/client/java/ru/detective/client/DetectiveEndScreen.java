package ru.detective.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.detective.network.DetectivePayloads;

/** Полностью чёрный экран секретной концовки. ESC закрывает, чтобы можно было осмотреть зал. */
public final class DetectiveEndScreen extends Screen {
    private final DetectivePayloads.SecretEnding ending;

    public DetectiveEndScreen(DetectivePayloads.SecretEnding ending) {
        super(Component.literal("Итог"));
        this.ending = ending;
    }

    @Override protected void init() { }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // Непрозрачный чёрный фон — вместо ванильного меню/панорамы.
        g.fill(0, 0, width, height, 0xFF000000);
        String[] lines = switch (ending.outcome()) {
            case "SECRET_KILLER_AT_LARGE" -> new String[]{"А кто настоящий убийца? 😈"};
            case "SECRET_SAVED" -> new String[]{
                    "Вы спасли этот вечер! 🍷",
                    "Убрано человек: " + ending.kills(),
                    "Ошибок следствия: " + ending.mistakes()};
            case "SECRET_DOOMED" -> new String[]{"Этот особняк уже не спасти.. 😵"};
            default -> new String[]{"Дело завершено."};
        };
        int center = height / 2;
        for (int i = 0; i < lines.length; i++)
            g.centeredText(font, lines[i], width / 2, center - (lines.length - 1) * 18 / 2 + i * 24,
                    0xFFFFFFFF);
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    @Override public boolean isPauseScreen() { return false; }
}
