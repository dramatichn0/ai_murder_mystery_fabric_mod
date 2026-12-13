package ru.detective;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.Permissions;
import ru.detective.core.game.GamePhase;
import ru.detective.core.game.GameSnapshot;

import java.util.Locale;
import java.util.UUID;

/** Команды с серверной проверкой прав. Отладочная симуляция — не подмена готовности ML. */
public final class DetectiveCommands {
    private DetectiveCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
                                CommandBuildContext context, Commands.CommandSelection selection) {
        var root = Commands.literal("detective").executes(c -> show(c.getSource()));
        root.then(Commands.literal("talk")
                .then(Commands.argument("npc", StringArgumentType.word())
                        .then(Commands.argument("question", StringArgumentType.greedyString())
                                .executes(c -> guarded(c.getSource(), () -> DetectiveMod.askNpc(
                                        c.getSource().getServer(), c.getSource().getPlayerOrException(),
                                        StringArgumentType.getString(c, "npc"), StringArgumentType.getString(c, "question")))))));
        root.then(Commands.literal("whisper")
                .then(Commands.argument("target", StringArgumentType.word())
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(c -> guarded(c.getSource(), () -> DetectiveMod.ghostWhisper(
                                        c.getSource().getServer(), c.getSource().getPlayerOrException(),
                                        StringArgumentType.getString(c, "target"), StringArgumentType.getString(c, "text")))))));
        root.then(Commands.literal("journal").executes(c -> guarded(c.getSource(), () ->
                DetectiveMod.openJournal(c.getSource().getServer(), c.getSource().getPlayerOrException()))));
        root.then(Commands.literal("accuse").executes(c -> guarded(c.getSource(), () ->
                DetectiveMod.game().requestAccusation(c.getSource().getPlayerOrException().getUUID()))));
        root.then(Commands.literal("vote").then(Commands.argument("npc", StringArgumentType.word())
                .suggests((c, b) -> {
                    DetectiveMod.game().snapshot().aliveNpcIds().forEach(b::suggest);
                    b.suggest("abstain");
                    return b.buildFuture();
                }).executes(c -> guarded(c.getSource(), () -> {
                    UUID voter = c.getSource().getPlayerOrException().getUUID();
                    String npc = StringArgumentType.getString(c, "npc");
                    if (npc.equals("abstain")) DetectiveMod.game().abstain(voter);
                    else DetectiveMod.game().vote(voter, npc);
                }))));
        root.then(Commands.literal("start").requires(DetectiveCommands::admin).executes(c ->
                guarded(c.getSource(), () -> {
                    DetectiveMod.startRound(c.getSource().getServer());
                    c.getSource().sendSuccess(() -> Component.literal(
                            "Дело начато. NPC размещены рядом с группой; локальный ML: " +
                                    (DetectiveMod.sidecar() != null && DetectiveMod.sidecar().ready() ? "готов" : "запускается; ответы временно будут текстовыми")), false);
                })));
        root.then(Commands.literal("killer").requires(DetectiveCommands::admin).executes(c -> {
            try {
                if (c.getSource().getEntity() == null) {
                    c.getSource().sendFailure(Component.literal("Команда доступна только игроку."));
                    return 0;
                }
                String killer = DetectiveMod.adminKillerName();
                String id = DetectiveMod.adminKillerId();
                c.getSource().sendSuccess(() -> Component.literal("ТЕСТ: убийца в активном деле — " + killer + " (" + id + ")"), false);
                return 1;
            } catch (IllegalStateException failure) {
                c.getSource().sendFailure(Component.literal(failure.getMessage()));
                return 0;
            }
        }));
        root.then(Commands.literal("knife").requires(DetectiveCommands::admin).executes(c -> guarded(c.getSource(), () -> {
            var player = c.getSource().getPlayerOrException();
            player.getInventory().add(new net.minecraft.world.item.ItemStack(DetectiveItems.KITCHEN_KNIFE));
            c.getSource().sendSuccess(() -> Component.literal(
                    "Выдан кухонный нож (detective:kitchen_knife)."), false);
        })));
        root.then(Commands.literal("stop").requires(DetectiveCommands::admin).executes(c ->
                guarded(c.getSource(), DetectiveMod::stopRound)));
        root.then(Commands.literal("reload").requires(DetectiveCommands::admin).executes(c -> guarded(c.getSource(), () -> {
            if (DetectiveMod.game().snapshot().phase() != GamePhase.LOBBY) throw new IllegalStateException("Перезагрузка доступна только в lobby");
            DetectiveMod.reloadConfig();
            c.getSource().sendSuccess(() -> Component.literal("Конфигурация и профили NPC перечитаны."), false);
        })));
        root.then(Commands.literal("bench").requires(DetectiveCommands::admin).executes(c -> {
            var sidecar = DetectiveMod.sidecar();
            if (sidecar == null || !sidecar.ready()) {
                c.getSource().sendFailure(Component.literal("Локальный ML недоступен; bench не выполнен.")); return 0;
            }
            try {
                var result = sidecar.get("/v1/bench", java.time.Duration.ofSeconds(5));
                c.getSource().sendSuccess(() -> Component.literal("Sidecar bench: " + result), false);
                return 1;
            } catch (Exception e) { c.getSource().sendFailure(Component.literal("Ошибка bench: " + e.getMessage())); return 0; }
        }));
        root.then(Commands.literal("voicetest").requires(DetectiveCommands::admin).executes(c -> {
            var sidecar = DetectiveMod.sidecar();
            boolean mlReady = sidecar != null && sidecar.ready();
            c.getSource().sendSuccess(() -> Component.literal("Проверка: sidecar=" + (mlReady ? "ready" : "unavailable") +
                    "; Plasmo capture/playback=" + (DetectiveMod.voiceReady() ? "registered" : "not integrated")), false);
            return mlReady && DetectiveMod.voiceReady() ? 1 : 0;
        }));
        root.then(Commands.literal("skip").requires(DetectiveCommands::admin).executes(c ->
                guarded(c.getSource(), () -> {
                    requireDebug();
                    DetectiveMod.game().skipPhase();
                })));
        root.then(Commands.literal("phase").requires(DetectiveCommands::admin)
                .then(Commands.argument("name", StringArgumentType.word()).suggests((c, b) -> {
                    for (GamePhase phase : GamePhase.values()) b.suggest(phase.name().toLowerCase(Locale.ROOT));
                    return b.buildFuture();
                }).executes(c -> guarded(c.getSource(), () -> {
                    requireDebug();
                    DetectiveMod.game().forcePhase(GamePhase.valueOf(
                            StringArgumentType.getString(c, "name").toUpperCase(Locale.ROOT)));
                }))));
        root.then(Commands.literal("debug").requires(DetectiveCommands::admin).executes(c -> {
            var state = DetectiveMod.game().snapshot();
            c.getSource().sendSuccess(() -> Component.literal("epoch=" + state.epoch() +
                    "; старт: 9 невиновных (7 NPC + 2 игрока), порог=" + DetectiveMod.config().killerWinThreshold() +
                    "; TTS voice_instruct=false; ML=" + (DetectiveMod.sidecar() != null && DetectiveMod.sidecar().ready()) +
                    "; Plasmo voice=" + DetectiveMod.voiceReady()), false);
            return show(c.getSource());
        }).then(Commands.literal("ready").executes(c -> guarded(c.getSource(), () -> {
            requireDebug();
            DetectiveMod.game().ready();
            c.getSource().sendSuccess(() -> Component.literal("DEBUG: симуляция без ML и сущностей NPC"), false);
        }))));
        dispatcher.register(root);
    }

    private static boolean admin(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    private static void requireDebug() {
        if (!DetectiveMod.config().debug())
            throw new IllegalStateException("Симуляция доступна только при debug=true в конфиге; готовность ML не подменяется.");
    }

    private static int show(CommandSourceStack source) {
        GameSnapshot s = DetectiveMod.game().snapshot();
        source.sendSuccess(() -> Component.literal("Детектив: " + s.phase() + ", раунд " + s.round() +
                ", невиновных " + s.innocentCount() + ", исход " + s.outcome()), false);
        return 1;
    }

    private static int guarded(CommandSourceStack source, CheckedAction action) {
        try {
            action.run();
            return show(source);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            source.sendFailure(Component.literal(failure.getMessage()));
            return 0;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException failure) {
            source.sendFailure(Component.literal("Команда доступна только игроку."));
            return 0;
        }
    }

    @FunctionalInterface
    private interface CheckedAction {
        void run() throws com.mojang.brigadier.exceptions.CommandSyntaxException;
    }
}
