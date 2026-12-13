package ru.detective.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import ru.detective.DetectiveMod;
import ru.detective.network.DetectivePayloads;
import ru.detective.runtime.NpcHumanEntity;

/** Регистрация только клиентского рендера; никогда не на выделенном сервере. */
public final class DetectiveClient implements ClientModInitializer {
    private static final int MAX_SUBTITLES_ON_HUD = 8;
    private static KeyMapping openJournal;

    private static void drawHints(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Minecraft client) {
        if (client.screen != null || client.player == null) return;
        int right = graphics.guiWidth() - 8;
        int y = graphics.guiHeight() - 54;
        String voiceHint = plasmoVoiceKey() + "  Голос";
        int width = Math.min(148, Math.max(128,
                Math.max(client.font.width("ПКМ  Поговорить"), client.font.width(voiceHint)) + 16));
        graphics.fill(right - width, y - 6, right, y + 44, 0xB0101218);
        graphics.text(client.font, "J  Журнал", right - width + 8, y, 0xFFE5C07B);
        graphics.text(client.font, "ПКМ  Поговорить", right - width + 8, y + 14, 0xFFFFFFFF);
        graphics.text(client.font, voiceHint, right - width + 8, y + 28, 0xFFB9C7D0);
    }

    private static String phaseName(String phase) {
        return switch (phase) {
            case "investigation" -> "Расследование";
            case "meeting" -> "Обсуждение";
            case "accusation" -> "Голосование";
            case "punishment" -> "Изгнание";
            case "no_decision" -> "Не определились";
            case "hunt" -> "Охота";
            case "results" -> "Итоги";
            default -> "Подготовка";
        };
    }

    private static String objective(String phase) {
        return switch (phase) {
            case "investigation" -> "Соберите показания";
            case "meeting" -> "Обсудите версию";
            case "accusation" -> "Выберите подозреваемого";
            case "punishment" -> "Изгнанный упрекает вас";
            case "no_decision" -> "Никто не избран — ждите охоты";
            case "hunt" -> "Спрячьтесь от убийцы";
            case "results" -> "Итоги дела";
            default -> "Поговорите с жильцами";
        };
    }

    private static void drawInvestigationPanel(net.minecraft.client.gui.GuiGraphicsExtractor g, Minecraft client) {
        var phase = DetectiveClientState.phase();
        if (phase == null || client.screen != null) return;
        int x = 8, y = 34, w = Math.min(270, g.guiWidth() / 2 - 12), h = 52;
        g.fill(x, y, x + w, y + h, 0xB0101218);
        g.fill(x, y, x + 3, y + h, "hunt".equals(phase.phase()) ? 0xFFE06C75 : 0xFFE5C07B);
        int left = x + 10;
        g.text(client.font, "Цель: " + objective(phase.phase()), left, y + 7, 0xFFFFFFFF);
        g.text(client.font, "Показаний: " + DetectiveClientState.journalSize(), left, y + 23, 0xFFB9C7D0);
        g.text(client.font, "J — журнал", left, y + 39, 0xFFE5C07B);
    }

    /** Читает клавишу push-to-talk PlasmoVoice из его живого конфига, по умолчанию — Left Alt. */
    private static String plasmoVoiceKey() {
        try {
            var instance = su.plo.voice.client.ModVoiceClient.INSTANCE;
            if (instance == null) return "LAlt";
            var hotkey = instance.getConfig().getKeyBindings().getHotkey("key.plasmovoice.proximity.ptt");
            if (hotkey.isEmpty()) return "LAlt";
            for (var key : hotkey.get().getKeys()) {
                if (key.getType() == su.plo.voice.api.client.config.hotkey.Hotkey.Type.KEYSYM) {
                    String name = org.lwjgl.glfw.GLFW.glfwGetKeyName(key.getCode(), 0);
                    if (name != null && !name.isBlank()) return name.toUpperCase(java.util.Locale.ROOT);
                    return switch (key.getCode()) {
                        case org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_ALT -> "LAlt";
                        case org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_ALT -> "RAlt";
                        case org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT -> "LShift";
                        case org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SHIFT -> "RShift";
                        case org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_CONTROL -> "LCtrl";
                        case org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_CONTROL -> "RCtrl";
                        case org.lwjgl.glfw.GLFW.GLFW_KEY_CAPS_LOCK -> "CapsLk";
                        default -> "PTT";
                    };
                }
            }
            return "мышь";
        } catch (Throwable ignored) {
            // PlasmoVoice не инициализирован — используем привязку по умолчанию.
        }
        return "LAlt";
    }
    private static int emotionColor(String emotion) {
        return switch (emotion) {
            case "suspicious", "fearful" -> 0xFFE06C75;
            case "confident", "happy" -> 0xFF98C379;
            case "sad" -> 0xFF61AFEF;
            case "angry" -> 0xFFE5C07B;
            default -> 0xFFABB2BF;
        };
    }

    @Override
    public void onInitializeClient() {
        var controls = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(DetectiveMod.MOD_ID, "controls"));
        openJournal = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.detective.journal", 74, controls));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.SUBTITLE_TYPE,
                (payload, context) -> context.client().execute(() -> DetectiveClientState.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.NPC_STATE_TYPE,
                (payload, context) -> context.client().execute(() -> DetectiveClientState.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.PHASE_TYPE,
                (payload, context) -> context.client().execute(() -> DetectiveClientState.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.JOURNAL_TYPE,
                (payload, context) -> context.client().execute(() -> DetectiveClientState.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.ROSTER_TYPE,
                (payload, context) -> context.client().execute(() -> DetectiveClientState.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.KICK_VOTES_TYPE,
                (payload, context) -> context.client().execute(() -> DetectiveClientState.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.OPEN_JOURNAL_TYPE,
                (payload, context) -> context.client().execute(() -> context.client().setScreen(new DetectiveJournalScreen())));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.ALERT_TYPE,
                (payload, context) -> context.client().execute(() -> DetectiveClientState.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(DetectivePayloads.SECRET_ENDING_TYPE,
                (payload, context) -> context.client().execute(() -> {
                    DetectiveClientState.accept(payload);
                    if (context.client().player != null)
                        context.client().setScreen(new DetectiveEndScreen(payload));
                }));
        // Сброс всего HUD-состояния при отключении: ничто (особенно полоса фазы) не должно переходить в следующую сессию.
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {
                    DetectiveClientState.clear();
                    DetectiveMusic.clear();
                });
        LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (type == ru.detective.runtime.NpcHumanEntity.TYPE) {
                @SuppressWarnings({"rawtypes", "unchecked"})
                var layer = new NpcSpeechIndicatorLayer((net.minecraft.client.renderer.entity.RenderLayerParent) renderer);
                helper.register(layer);
            }
        });
        // Регистрируем позу трупа из npc_died.json как отдельный слой модели Minecraft.
        net.fabricmc.fabric.api.client.rendering.v1.ModelLayerRegistry.registerModelLayer(
                ru.detective.client.NpcDiedModel.LAYER_LOCATION,
                ru.detective.client.NpcDiedModel::createBodyLayer);
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                ru.detective.runtime.NpcHumanEntity.TYPE, NpcHumanRenderer::new);
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(DetectiveMod.MOD_ID, "subtitles"), (graphics, delta) -> {
            Minecraft client = Minecraft.getInstance();
            var phase = DetectiveClientState.phase();
            drawInvestigationPanel(graphics, client);
            if (phase != null && client.screen == null && phase.totalSeconds() > 0) {
                int barWidth = Math.min(300, graphics.guiWidth() - 32);
                int barX = (graphics.guiWidth() - barWidth) / 2;
                int barY = 8;
                graphics.fill(barX, barY, barX + barWidth, barY + 8, 0xC0000000);
                // Длина заполнения — доля оставшегося времени реальной длительности фазы.
                int secondsLeft = DetectiveClientState.phaseSecondsRemaining();
                float progress = Math.max(0.0F, Math.min(1.0F, secondsLeft / (float) phase.totalSeconds()));
                 graphics.fill(barX + 1, barY + 1, barX + 1 + (int) ((barWidth - 2) * progress), barY + 7, 0xFFE5C07B);
                 String status = phaseName(phase.phase()) + " · осталось " + secondsLeft + " сек.";
                 int statusWidth = client.font.width(status);
                 graphics.text(client.font, status, barX + (barWidth - statusWidth) / 2, barY + 12, 0xFFFFFFFF);
            }
            DetectiveClientState.alert();
            if (phase != null && "hunt".equals(phase.phase())) {
                graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), 0x28000000);
            }
            var lines = DetectiveClientState.subtitles();
            int width = Math.min(360, graphics.guiWidth() - 24);
            int x = (graphics.guiWidth() - width) / 2;
            int y = graphics.guiHeight() - 86;
            int shown = 0;
            for (int i = lines.size() - 1; i >= 0; i--) {
                if (shown >= MAX_SUBTITLES_ON_HUD) break;
                var line = lines.get(i);
                shown++;
                int boxHeight = 42;
                graphics.fill(x, y, x + width, y + boxHeight, 0xC0101218);
                graphics.fill(x, y, x + 3, y + boxHeight, emotionColor(line.emotion()));
                graphics.text(client.font, line.displayName() + "  ·  " + line.emotion(), x + 10, y + 6, 0xFFE5C07B);
                graphics.textWithWordWrap(client.font, net.minecraft.network.chat.Component.literal(line.sentence()), x + 10, y + 19, width - 18, 0xFFFFFFFF);
                y -= boxHeight + 5;
            }
            drawHints(graphics, client);
        });
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player != player || client.screen != null || !(entity instanceof NpcHumanEntity npc))
                return net.minecraft.world.InteractionResult.PASS;
            if (DetectiveClientState.phase() != null && !"investigation".equals(DetectiveClientState.phase().phase()))
                return net.minecraft.world.InteractionResult.PASS;
            var roster = DetectiveClientState.roster();
            if (roster == null) return net.minecraft.world.InteractionResult.PASS;
            for (int i = 0; i < roster.ids().size(); i++) {
                if (roster.ids().get(i).equals(npc.profileId())) {
                    openNpcChat(client, npc.profileId(), roster.names().get(i));
                    return net.minecraft.world.InteractionResult.SUCCESS;
                }
            }
            return net.minecraft.world.InteractionResult.PASS;
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            DetectiveMusic.update();
            if (openJournal.consumeClick() && client.player != null)
                ClientPlayNetworking.send(new DetectivePayloads.JournalRequest());
            // Во время загрузки/выгрузки мира level может быть null — нельзя стирать всё состояние,
            // иначе пришедшие голоса/журнал исчезают на следующем тике.
            if (client.level != null) DetectiveClientState.prune(client.level.getGameTime());
        });
        DetectiveMod.LOGGER.info("Клиент Детектив инициализирован; субтитры/журнал готовы к серверным данным");
    }

    private static void openNpcChat(Minecraft client, String npcId, String npcName) {
        if (client.player == null || client.screen != null) return;
        client.setScreen(new NpcChatScreen(npcId, npcName));
    }
}
