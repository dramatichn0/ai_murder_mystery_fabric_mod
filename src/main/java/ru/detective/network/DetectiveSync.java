package ru.detective.network;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import ru.detective.core.game.DetectiveGame;
import ru.detective.core.game.GameEvent;
import ru.detective.core.game.GameRules;
import ru.detective.core.game.GameSnapshot;

/** Отдаёт только публичное состояние игры; личность убийцы не попадает в пакеты. */
public final class DetectiveSync {
    private long lastEventSequence;
    private long lastEpoch = Long.MIN_VALUE;
    private long lastRosterRefreshTick = Long.MIN_VALUE;
    private int lastSecondsRemaining = Integer.MIN_VALUE;
    private GameSnapshot lastSnapshot;
    private long lastEndingEpoch = Long.MIN_VALUE;

    public void sendCurrent(MinecraftServer server, DetectiveGame game, ServerPlayer only) {
        if (game == null) return;
        if (game.snapshot().phase() == ru.detective.core.game.GamePhase.LOBBY) {
            lastEpoch = game.snapshot().epoch();
            sendRoster(game, only);
            ServerPlayNetworking.send(only, ru.detective.DetectiveMod.currentKickVotes());
            return;
        }
        if (!game.isLivingInvestigator(only.getUUID())) return;
        lastEpoch = game.snapshot().epoch();
        sendPhase(server, game.snapshot(), game.rules(), only);
        sendRoster(game, only);
        ServerPlayNetworking.send(only, ru.detective.DetectiveMod.currentKickVotes());
        for (GameEvent event : game.journal()) if (isPublic(event)) sendJournal(only, event);
    }

    public void openJournal(MinecraftServer server, DetectiveGame game, ServerPlayer player) {
        if (game == null) return;
        lastEpoch = game.snapshot().epoch();
        if (!game.isLivingInvestigator(player.getUUID())) return;
        if (game.snapshot().phase() == ru.detective.core.game.GamePhase.LOBBY) {
            sendRoster(game, player);
            ServerPlayNetworking.send(player, ru.detective.DetectiveMod.currentKickVotes());
            ServerPlayNetworking.send(player, new DetectivePayloads.OpenJournal());
            return;
        }
        sendPhase(server, game.snapshot(), game.rules(), player);
        sendRoster(game, player);
        ServerPlayNetworking.send(player, ru.detective.DetectiveMod.currentKickVotes());
        for (GameEvent event : game.journal()) if (isPublic(event)) sendJournal(player, event);
        ServerPlayNetworking.send(player, new DetectivePayloads.OpenJournal());
    }

    public void tick(MinecraftServer server, DetectiveGame game) {
        if (game == null) return;
        GameSnapshot snapshot = game.snapshot();
        GameSnapshot previousSnapshot = lastSnapshot;
        if (snapshot.phase() == ru.detective.core.game.GamePhase.LOBBY) {
            lastEventSequence = game.journal().stream().mapToLong(GameEvent::sequence).max().orElse(lastEventSequence);
            lastSnapshot = snapshot;
            lastEpoch = snapshot.epoch();
            lastEndingEpoch = Long.MIN_VALUE;
            return;
        }
        // Секретные концовки — отдельный payload для чёрного экрана.
        if (snapshot.phase() == ru.detective.core.game.GamePhase.RESULTS
                && isSecretOutcome(snapshot.outcome()) && lastEndingEpoch != snapshot.epoch()) {
            lastEndingEpoch = snapshot.epoch();
            var ending = new DetectivePayloads.SecretEnding(snapshot.outcome().name(),
                    snapshot.playerKills(), snapshot.mistakes());
            for (ServerPlayer p : server.getPlayerList().getPlayers())
                ServerPlayNetworking.send(p, ending);
        }
        boolean epochChanged = snapshot.epoch() != lastEpoch;
        int secondsRemaining = phaseSeconds(snapshot, game.rules());
        long tick = server.overworld().getGameTime();
        if (snapshot.epoch() != lastEpoch || previousSnapshot == null || snapshot.phase() != previousSnapshot.phase()) {
            String phase = switch (snapshot.phase()) {
                case INVESTIGATION -> "Расследование начинается: поговорите с жильцами и проверьте их алиби.";
                case MEETING -> "Через 20 секунд начнётся собрание. Просьба собраться в главном зале для выбора убийцы.";
                case ACCUSATION -> "Голосование началось: сравните показания и решите, кому доверять.";
                case PUNISHMENT -> "Вы изгнали невиновного. Он заперся в спальне и не забудет вам этого.";
                case NO_DECISION -> "Игроки не смогли определиться с подозреваемым..";
                case HUNT -> snapshot.huntTimed()
                        ? "Охота началась: срочно прячьтесь от убийцы."
                        : "Охотник вышел на тропу! Добейте его ножом, пока не поздно.";
                case RESULTS -> "Дело завершено: откройте журнал, чтобы просмотреть ход расследования.";
                default -> "";
            };
            if (!phase.isBlank()) {
                var alert = new DetectivePayloads.Alert("phase", switch (snapshot.phase()) {
                    case INVESTIGATION -> "РАССЛЕДОВАНИЕ"; case MEETING, ACCUSATION -> "СОБРАНИЕ";
                    case PUNISHMENT -> "ИЗГНАНИЕ"; case NO_DECISION -> "НЕ ОПРЕДЕЛИЛИСЬ"; case HUNT -> "ОХОТА"; default -> "ИТОГИ";
                }, phase);
                for (ServerPlayer player : server.getPlayerList().getPlayers())
                    if (game.isLivingInvestigator(player.getUUID())) ServerPlayNetworking.send(player, alert);
            }
        }
        if (tick != lastRosterRefreshTick) {
            lastRosterRefreshTick = tick;
            sendRoster(server, game);
        }
        // Лобби/загрузка: полосу фаз не рассылаем — она появляется только после /start.
        if (snapshot.phase() == ru.detective.core.game.GamePhase.LOBBY
                || snapshot.phase() == ru.detective.core.game.GamePhase.LOADING) {
            lastSnapshot = snapshot;
            lastEpoch = snapshot.epoch();
            lastSecondsRemaining = -1;
            return;
        }
        // Голоса рассылает DetectiveMod.refreshKickVotes() при каждом изменении состояния.
        // Здесь дублирующей отправки нет, чтобы не перезаписывать свежий счётчик старым пакетом.
        if (epochChanged || secondsRemaining != lastSecondsRemaining) {
            if (epochChanged) sendRoster(server, game);
            lastEpoch = snapshot.epoch();
            lastSecondsRemaining = secondsRemaining;
            sendPhase(server, snapshot, game.rules());
        }
        lastSnapshot = snapshot;
        for (GameEvent event : game.journal()) {
            if (event.sequence() <= lastEventSequence) continue;
            lastEventSequence = event.sequence();
            if (isPublic(event)) {
                if (event.type().equals("NPC_KILLED")) sendRoster(server, game);
                if (event.type().equals("NPC_KILLED")) {
                    var alert = new DetectivePayloads.Alert("murder", "", "");
                    for (ServerPlayer player : server.getPlayerList().getPlayers())
                        if (game.isLivingInvestigator(player.getUUID())) ServerPlayNetworking.send(player, alert);
                }
                sendJournal(server, event);
            }
        }
        if (snapshot.phase() == ru.detective.core.game.GamePhase.RESULTS) {
            for (ServerPlayer player : server.getPlayerList().getPlayers())
                if (game.capturedInvestigators().contains(player.getUUID()))
                    for (GameEvent event : game.journal()) if (isPublic(event)) sendJournal(player, event);
        }
    }

    public void sendRoster(MinecraftServer server, DetectiveGame game) {
        var profiles = ru.detective.DetectiveMod.npcProfilesForJournal();
        var state = game.snapshot();
        java.util.List<String> ids = new java.util.ArrayList<>(), names = new java.util.ArrayList<>(), roles = new java.util.ArrayList<>();
        java.util.List<Boolean> dead = new java.util.ArrayList<>();
        java.util.Set<String> aliveSent = new java.util.HashSet<>();
        for (var profile : profiles) if (state.aliveNpcIds().contains(profile.id()) || state.phase() != ru.detective.core.game.GamePhase.LOBBY) {
            ids.add(profile.id()); names.add(profile.name()); roles.add(profile.role());
            dead.add(!state.aliveNpcIds().contains(profile.id()) || !aliveSent.add(profile.id()));
        }
        var packet = new DetectivePayloads.Roster(state.epoch(), ids, names, roles, dead);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, packet);
    }

    private void sendRoster(DetectiveGame game, ServerPlayer player) {
        var profiles = ru.detective.DetectiveMod.npcProfilesForJournal();
        var state = game.snapshot();
        java.util.List<String> ids = new java.util.ArrayList<>(), names = new java.util.ArrayList<>(), roles = new java.util.ArrayList<>();
        java.util.List<Boolean> dead = new java.util.ArrayList<>();
        java.util.Set<String> aliveSent = new java.util.HashSet<>();
        for (var profile : profiles) if (state.aliveNpcIds().contains(profile.id()) || state.phase() != ru.detective.core.game.GamePhase.LOBBY) {
            ids.add(profile.id()); names.add(profile.name()); roles.add(profile.role());
            dead.add(!state.aliveNpcIds().contains(profile.id()) || !aliveSent.add(profile.id()));
        }
        ServerPlayNetworking.send(player, new DetectivePayloads.Roster(state.epoch(), ids, names, roles, dead));
    }

    private int investigationLimit(GameSnapshot state, GameRules rules) {
        return state.round() <= 1 ? rules.investigationSeconds()
                : rules.investigationSeconds() * ru.detective.core.game.DetectiveGame.POST_HUNT_INVESTIGATION_MULTIPLIER;
    }

    private int phaseSeconds(GameSnapshot state, GameRules rules) {
        int limit = switch (state.phase()) {
            case INVESTIGATION -> investigationLimit(state, rules);
            case MEETING -> 20;
            case ACCUSATION -> rules.accusationTimeoutSeconds();
            case PUNISHMENT, NO_DECISION -> 20;
            case HUNT -> state.huntTimed() ? rules.huntSeconds() : 0;
            default -> 0;
        };
        return Math.max(0, limit - (int) Math.min(Integer.MAX_VALUE, state.phaseElapsedSeconds()));
    }

    private boolean isSecretOutcome(ru.detective.core.game.GameOutcome outcome) {
        return outcome == ru.detective.core.game.GameOutcome.SECRET_KILLER_AT_LARGE
                || outcome == ru.detective.core.game.GameOutcome.SECRET_SAVED
                || outcome == ru.detective.core.game.GameOutcome.SECRET_DOOMED;
    }

    /** Полная длительность текущей фазы; клиент масштабирует по ней полосу таймера. */
    private int phaseTotal(GameSnapshot state, GameRules rules) {
        return switch (state.phase()) {
            case INVESTIGATION -> investigationLimit(state, rules);
            case MEETING -> 20;
            case ACCUSATION -> rules.accusationTimeoutSeconds();
            case PUNISHMENT, NO_DECISION -> 20;
            case HUNT -> state.huntTimed() ? rules.huntSeconds() : 0;
            default -> 0;
        };
    }

    private void sendPhase(MinecraftServer server, GameSnapshot state, GameRules rules) {
        sendPhase(server.getPlayerList().getPlayers(), state, phaseSeconds(state, rules), phaseTotal(state, rules));
    }

    private void sendPhase(MinecraftServer server, GameSnapshot state, GameRules rules, ServerPlayer only) {
        sendPhase(java.util.List.of(only), state, phaseSeconds(state, rules), phaseTotal(state, rules));
    }

    private void sendPhase(java.util.Collection<ServerPlayer> recipients, GameSnapshot state, int left, int total) {
        DetectivePayloads.Phase packet = new DetectivePayloads.Phase(
                state.phase().name().toLowerCase(java.util.Locale.ROOT), state.round(), state.epoch(), left, total);
        for (ServerPlayer player : recipients) ServerPlayNetworking.send(player, packet);
    }

    private void sendJournal(MinecraftServer server, GameEvent event) {
        sendJournal(server.getPlayerList().getPlayers(), event);
    }

    private void sendJournal(ServerPlayer player, GameEvent event) {
        sendJournal(java.util.List.of(player), event);
    }

    private void sendJournal(java.util.Collection<ServerPlayer> recipients, GameEvent event) {
        String subject = event.subject();
        String detail = event.detail();
        String sourceKind = event.sourceKind();
        if ("TESTIMONY".equals(event.type()) && subject.startsWith("player:")) {
            subject = subject.substring("player:".length());
            sourceKind = "PLAYER";
        }
        DetectivePayloads.Journal packet = new DetectivePayloads.Journal(event.sequence(), event.epoch(), event.round(),
                event.phase().name().toLowerCase(java.util.Locale.ROOT), event.type(), subject, detail, true,
                sourceKind);
        for (ServerPlayer player : recipients) ServerPlayNetworking.send(player, packet);
    }

    private boolean isPublic(GameEvent event) {
        return switch (event.type()) {
            case "PHASE_CHANGED", "STARTED", "VOTED", "NPC_EXILED", "NPC_KILLED",
                 "INVESTIGATOR_CAPTURED", "CLUE_FOUND", "WITNESS", "FINISHED", "TESTIMONY",
                 "CONTRADICTION" -> true;
            default -> false;
        };
    }
}
