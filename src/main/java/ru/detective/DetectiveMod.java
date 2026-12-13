package ru.detective;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import ru.detective.network.DetectivePayloads;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.detective.core.config.DetectiveConfig;
import ru.detective.core.game.DetectiveGame;
import ru.detective.core.game.GameSnapshot;
import ru.detective.runtime.SidecarProcess;
import ru.detective.network.DetectiveNetworking;
import ru.detective.network.DetectiveSync;
import ru.detective.core.npc.NpcProfile;
import ru.detective.core.npc.NpcProfiles;
import ru.detective.core.npc.RelationshipScene;
import ru.detective.core.npc.RelationshipEvent;
import ru.detective.core.casefile.CaseFile;
import ru.detective.core.casefile.CaseGenerator;
import ru.detective.core.casefile.MansionRoom;
import ru.detective.runtime.NpcSpawner;
import ru.detective.runtime.KillerHuntGoal;
import ru.detective.runtime.MansionNavigation;
import ru.detective.runtime.NpcMeetingScheduler;
import ru.detective.runtime.DialogueService;
import net.minecraft.server.level.ServerLevel;
import ru.detective.runtime.NpcHumanEntity;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.world.InteractionResult;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class DetectiveMod implements ModInitializer {
    public static final String MOD_ID = "detective";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static DetectiveGame game;
    private static DetectiveConfig config;
    private static SidecarProcess sidecar;
    private static DetectiveSync sync;
    private static List<NpcProfile> npcProfiles = List.of();
    private static CaseFile activeCase;
    private static NpcSpawner npcSpawner;
    private static List<NpcHumanEntity> spawnedNpcs = List.of();
    private static DialogueService dialogue;
    private static ru.detective.runtime.DetectiveVoiceAddon voiceAddon;
    private static ru.detective.runtime.TtsPlaybackService ttsPlayback;
    private static volatile boolean voiceReady;
    /** Зеркало фазы: пишется только в серверном потоке, читается клиентом (рендер). */
    private static volatile ru.detective.core.game.GamePhase cachedPhase = ru.detective.core.game.GamePhase.LOBBY;
    private static final java.util.Set<java.util.UUID> ghostsApplied = new java.util.HashSet<>();
    private static final java.util.Set<java.util.UUID> ghostWhisperUsed = new java.util.HashSet<>();
    private static java.util.UUID huntTarget;
    private static long huntContactSinceNanos;
    private static long huntEndNanos;
    private static boolean huntEndResolutionPending;
    /** Пока первый обход/охота не завершились убийством, жильцы говорят только мирное. */
    private static boolean firstMurderHappened;
    private static long huntPhaseEpoch = -1;
    /** Эпоха, на которой нож для охоты уже заспавнен (чтобы не дублировать его каждый тик). */
    private static long knifeSpawnEpoch = -1;
    /** Тик, когда убийца прячет нож после удара (~1 с удержания). */
    private static long killerKnifeHideTick = 0;
    private static final java.util.Map<java.util.UUID, Long> ambientCooldowns = new java.util.HashMap<>();
    private static final java.util.Map<UUID, java.util.Map<UUID, Integer>> liveRelations = new java.util.HashMap<>();
    /** Пары «нашедший → труп», которые уже отреагировали. Реакция строго один раз. */
    private static final java.util.Set<String> corpseReactions = new java.util.HashSet<>();
    private static final java.util.Map<java.util.UUID, java.util.UUID> huntPrey = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> huntPreyLockedAt = new java.util.HashMap<>();
    private static final java.util.Map<UUID, String> kickVotes = new java.util.HashMap<>();
    /** Подпись последнего состояния голосов, чтобы не рассылать одинаковые пакеты каждый тик. */
    private static DetectivePayloads.KickVotes lastBroadcastKickVotes;
    /** Эпоха, на которой голоса были сброшены после завершения голосования. */
    private static long votesClearedEpoch = -1;
    private static final java.util.Set<UUID> exiledNpcs = new java.util.HashSet<>();
    /** Изгнанные, которые реально дошли до спальни и получили статус «задержан». */
    private static final java.util.Set<UUID> detainedNpcs = new java.util.HashSet<>();
    /** Эпоха входа в ACCUSATION: для очистки решения предыдущего голосования. */
    private static long lastAccusationEpoch = -1;
    /** Эпоха входа в INVESTIGATION: решение прошлого раунда больше не действует. */
    private static long lastInvestigationEpoch = -1;
    /** Побег убийцы после убийства: таймер и точка в другой комнате. */
    private static long killerEscapeUntilTick;
    private static final java.util.Map<UUID, net.minecraft.core.BlockPos> killerEscapeSlots = new java.util.HashMap<>();
    private static String appliedAccusationTarget;
    private static final java.util.Map<UUID, String> caseNotes = new java.util.LinkedHashMap<>();
    /** Серверное сопоставление показаний: ложное алиби против опровержения свидетеля. */
    private static final ru.detective.core.game.ContradictionDetector contradictions =
            new ru.detective.core.game.ContradictionDetector();
    private static net.minecraft.server.MinecraftServer gameServer;
    /** Планировщик парных встреч NPC: меняет комнаты и сближает персонажей. */
    private static final NpcMeetingScheduler meetingScheduler = new NpcMeetingScheduler();
    /** Слоты в главном зале, назначенные на входе в фазу MEETING (по entity id). */
    private static final java.util.Map<Integer, net.minecraft.core.BlockPos> hallSlots = new java.util.HashMap<>();
    /** Эпоха, на которой была выполнена подготовка сбора, чтобы не повторять её каждый тик. */
    private static long meetingPreparedEpoch = -1;
    /** Точки разбегания по комнатам в последние 5 секунд голосования. */
    private static final java.util.Map<Integer, net.minecraft.core.BlockPos> fleeSlots = new java.util.HashMap<>();
    /** Подготовка разбегания уже выполнена в текущем окне голосования. */
    private static boolean fleePrepared = false;
    /** Принудительная немедленная перетасовка на границе голосования. */
    private static boolean fleeForced = false;
    /** Следующая перетасовка комнат во время охоты. */
    private static long nextFleeShuffleTick = 0;
    /** Связка «изгнанный NPC → спальня» и таймер его упреков в фазе наказания. */
    private static final java.util.Map<java.util.UUID, net.minecraft.core.BlockPos> punishedNpcRooms = new java.util.HashMap<>();
    /** Куда должен дойти изгнанный бот (спальня из конфига). */
    private static final java.util.Map<java.util.UUID, net.minecraft.core.BlockPos> exileDestinations = new java.util.HashMap<>();
    private static long punishmentPreparedEpoch = -1;
    private static long nextPunishmentLineTick = 0;
    private static int punishmentLineIndex = 0;
    /** Заготовленные упреки изгнанного в адрес следователей. */
    private static final String[] PUNISHMENT_LINES = {
            "Зачем ты так со мной поступил?.. Я же ничего не сделал!",
            "Ты выбрал меня... а настоящий убийца всё ещё гуляет здесь.",
            "Я сижу тут в спальне, а ты даже не заглянул проверить моё алиби.",
            "Ну что, доволен? Изгнал невиновного — теперь гордись собой.",
            "Я верил тебе. А ты поверил навету.",
            "Каждый тик сижу здесь и думаю: за что?..",
            "Ты ошибся. И теперь мне некуда идти.",
            "Если бы ты меня выслушал, ничего бы этого не было."
    };

    @Override
    public void onInitialize() {
        DetectiveItems.register();
        DetectiveSounds.register();
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            // Событие common: в одиночке оно стреляет и на клиентском потоке.
            // DetectiveGame привязан к серверному потоку — на клиенте ничего не
            // трогаем, атака уйдёт на сервер и callback вызовется там повторно.
            if (level.isClientSide()) return InteractionResult.PASS;
            if (!(entity instanceof NpcHumanEntity npc)) return InteractionResult.PASS;
            if (game == null || game.snapshot().phase() != ru.detective.core.game.GamePhase.HUNT
                    || !player.getItemBySlot(hand == net.minecraft.world.InteractionHand.OFF_HAND
                            ? net.minecraft.world.entity.EquipmentSlot.OFFHAND
                            : net.minecraft.world.entity.EquipmentSlot.MAINHAND).is(DetectiveItems.KITCHEN_KNIFE)) {
                return InteractionResult.FAIL;
            }
            // После успешного голосования за убийцу игрок с ножом может ударить
            // ЛЮБОГО бота: убийцу (счётчик ударов → победа) или мирного (труп +
            // секретные концовки). Убийца при этом жив и у него повышенное HP.
            float before = npc.getHealth();
            npc.hurt(level.damageSources().playerAttack(player), 4.0F);
            if (npc.getHealth() >= before) return InteractionResult.FAIL;
            if (isKiller(npc.getUUID())) {
                // Реальный урон + игровой счётчик: 4 удара ножом побеждают.
                game.hitKiller();
            } else {
                onPlayerKilledNpc(gameServer, (net.minecraft.server.level.ServerPlayer) player, npc);
            }
            return InteractionResult.SUCCESS;
        });
        config = DetectiveConfig.loadOrCreate();
        NpcHumanEntity.registerAttributes();
        DetectiveNetworking.registerCommon();
        ServerPlayNetworking.registerGlobalReceiver(ru.detective.network.DetectivePayloads.ASK_NPC_TYPE,
                (payload, context) -> context.server().execute(() -> {
                    try {
                        if (payload.npcId().length() > 32 || !payload.npcId().matches("[a-z0-9_]{1,32}"))
                            throw new IllegalArgumentException("Некорректное имя персонажа");
                        askNpc(context.server(), context.player(), payload.npcId(), payload.question());
                    }
                    catch (RuntimeException error) { context.player().sendSystemMessage(net.minecraft.network.chat.Component.literal(error.getMessage())); }
                }));
        ServerPlayNetworking.registerGlobalReceiver(ru.detective.network.DetectivePayloads.KICK_VOTE_TYPE,
                (payload, context) -> context.server().execute(() -> {
                    try { castKickVote(context.server(), context.player(), payload.npcId()); }
                    catch (RuntimeException error) { context.player().sendSystemMessage(net.minecraft.network.chat.Component.literal(error.getMessage())); }
                }));
        ServerPlayNetworking.registerGlobalReceiver(ru.detective.network.DetectivePayloads.JOURNAL_REQUEST_TYPE,
                (payload, context) -> context.server().execute(() -> {
                    if (sync != null) sync.openJournal(context.server(), game, context.player());
                }));
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            gameServer = server;
            game = new DetectiveGame(config.rules(), System::nanoTime);
            cachedPhase = ru.detective.core.game.GamePhase.LOBBY;
            sync = new DetectiveSync();
            npcProfiles = NpcProfiles.loadOrCreate();
            npcSpawner = new NpcSpawner();
            dialogue = new DialogueService();
            ghostsApplied.clear();
            ghostWhisperUsed.clear();
            resetRoundState();
            voiceAddon = new ru.detective.runtime.DetectiveVoiceAddon();
            su.plo.voice.api.server.PlasmoVoiceServer.getAddonsLoader().load(voiceAddon);
            voiceAddon.bind(server);
            sidecar = new SidecarProcess();
            sidecar.start();
        });
        CommandRegistrationCallback.EVENT.register(DetectiveCommands::register);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (game != null) {
                updateKillerKnifeHide(server);
                updateHuntEnd(server);
                game.tick();
                var snapshot = game.snapshot(); // один снапшот на тик, общий для всех обработчиков ниже
                cachedPhase = snapshot.phase(); // публикуем фазу для клиентских потоков (volatile в isChaseActive)
                // Голоса живут до конца фазы голосования; сброс — один раз на смене эпохи.
                // MEETING исключён: иначе переход в ACCUSATION следующим тиком обнулит свежий голос.
                if (snapshot.phase() == ru.detective.core.game.GamePhase.HUNT
                        || snapshot.phase() == ru.detective.core.game.GamePhase.NO_DECISION
                        || snapshot.phase() == ru.detective.core.game.GamePhase.RESULTS) {
                    if (votesClearedEpoch != snapshot.epoch()) {
                        votesClearedEpoch = snapshot.epoch();
                        kickVotes.clear();
                    }
                }
                // Новый раунд: решение прошлого голосования больше не действует.
                // Без этого appliedAccusationTarget оставался "killer" между
                // раундами, и杀手 в следующей охоте гнался за игроками вместо NPC.
                if (snapshot.phase() == ru.detective.core.game.GamePhase.INVESTIGATION
                        && lastInvestigationEpoch != snapshot.epoch()) {
                    lastInvestigationEpoch = snapshot.epoch();
                    appliedAccusationTarget = null;
                }
                // Каждое новое голосование начинается с чистого решения.
                if (snapshot.phase() == ru.detective.core.game.GamePhase.ACCUSATION
                        && lastAccusationEpoch != snapshot.epoch()) {
                    lastAccusationEpoch = snapshot.epoch();
                    appliedAccusationTarget = null;
                }
                // «Не определились» — отдельная ветка: НЕ читаем старые NPC_EXILED
                // из журнала (иначе прошлый раунд подменяет текущее голосование).
                if (snapshot.phase() == ru.detective.core.game.GamePhase.NO_DECISION) {
                    if (appliedAccusationTarget != DetectiveGame.ABSTAIN) {
                        appliedAccusationTarget = DetectiveGame.ABSTAIN;
                        applyAccusationConsequences(server, snapshot);
                    }
                } else if ((snapshot.phase() == ru.detective.core.game.GamePhase.HUNT
                        || snapshot.phase() == ru.detective.core.game.GamePhase.PUNISHMENT)
                        && appliedAccusationTarget == null) {
                    // Журнал фильтруем по текущему раунду: иначе stale-изгнание
                    // из прошлого раунда ломает ветку решения.
                    String exiled = null;
                    for (var event : game.journal())
                        if (event.type().equals("NPC_EXILED") && event.round() == snapshot.round())
                            exiled = event.subject();
                    if (exiled != null) {
                        appliedAccusationTarget = exiled;
                        applyAccusationConsequences(server, snapshot);
                    }
                }
                updateHunt(server, snapshot);
                refreshKickVotes(server);
                if (snapshot.phase() == ru.detective.core.game.GamePhase.MEETING) {
                    prepareMeeting(snapshot);
                } else {
                    clearMeetingState();
                }
                if (isFleeWindow(snapshot)) {
                    prepareFlee(snapshot);
                } else {
                    clearFleeState();
                }
                updatePunishment(server, snapshot);
                if (server.overworld() != null) {
                    meetingScheduler.tick(server.overworld(), spawnedNpcs,
                            snapshot.phase() == ru.detective.core.game.GamePhase.INVESTIGATION);
                }
                updateRelationshipScenes(server, snapshot);
                var living = snapshot.aliveNpcIds();
                spawnedNpcs.forEach(npc -> {
                    npc.tickRelationshipDisplay();
                    npc.tickCorpseDisplay();
                });
                if (!spawnedNpcs.isEmpty()) spawnedNpcs.removeIf(npc -> {
                    String npcId = npcProfiles.stream().filter(profile -> npc.entityTags().contains(NpcSpawner.TAG_PREFIX + profile.id()))
                            .map(NpcProfile::id).findFirst().orElse(null);
                    // Убитый NPC остаётся в мире как обнаруживаемый труп.
                     if (npcId == null || living.contains(npcId) || npc.isDeadPose()
                             || exiledNpcs.contains(npc.getUUID())) return false;
                    npc.discard();
                    return true;
                });
                for (java.util.UUID ghostId : game.capturedInvestigators()) {
                    if (ghostsApplied.add(ghostId)) {
                        var ghost = server.getPlayerList().getPlayer(ghostId);
                        if (ghost != null) {
                            ghost.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
                            ghost.sendSystemMessage(net.minecraft.network.chat.Component.literal("Вы стали призраком. Вы можете наблюдать за расследованием."));
                            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(ghost,
                                    new ru.detective.network.DetectivePayloads.Alert("death", "СМЕРТЬ", "Теперь вы призрак!"));
                        }
                    }
                }
                sync.tick(server, game);
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (sync != null) sync.sendCurrent(server, game, handler.player);
            sendNpcStatusesTo(handler.player);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            stopRound();
            if (dialogue != null) { dialogue.close(); dialogue = null; }
            if (ttsPlayback != null) { ttsPlayback.close(); ttsPlayback = null; }
            if (sidecar != null) {
                sidecar.close();
                sidecar = null;
            }
            if (voiceAddon != null) {
                voiceAddon.close();
                voiceAddon = null;
            }
            game = null;
            sync = null;
            gameServer = null;
            cachedPhase = ru.detective.core.game.GamePhase.LOBBY;
        });
        LOGGER.info("Детектив загружен; Qwen3-TTS 0.6B работает без voice_instruct по ограничению модели");
    }

    public static DetectiveGame game() { return game; }
    public static DetectiveConfig config() { return config; }
    public static List<NpcProfile> npcProfilesForJournal() { return List.copyOf(npcProfiles); }
    public static Identifier id(String path) { return Identifier.fromNamespaceAndPath(MOD_ID, path); }

    /**
     * Отправляет текстовый статус NPC ВСЕМ клиентам, без фильтров по дистанции,
     * роли и измерению — чтобы имя и состояние видели одинаково у всех игроков.
     */
    public static void broadcastNpcStatus(NpcHumanEntity npc, String state, String text, long endTick) {
        if (npc == null || gameServer == null) return;
        // Изгнанный в пути молчит: никаких статусных табличек, пока не станет detained.
        if (isExiled(npc.getUUID()) && !isDetained(npc.getUUID())
                && !"detained".equals(state)) return;
        for (net.minecraft.server.level.ServerPlayer player : gameServer.getPlayerList().getPlayers())
            sendNpcStatusTo(npc, state, text, endTick, player);
    }

    /** Постоянное имя над каждым живым NPC: рассылается всем клиентам при старте раунда. */
    private static void broadcastAllNpcNames(net.minecraft.server.MinecraftServer server) {
        for (NpcHumanEntity npc : spawnedNpcs)
            if (npc.isAlive())
                broadcastNpcStatus(npc, "idle", "", Long.MAX_VALUE);
    }

    /** Отправляет текущие статусы всех NPC одному клиенту (при подключении). */
    private static void sendNpcStatusesTo(net.minecraft.server.level.ServerPlayer player) {
        for (NpcHumanEntity npc : spawnedNpcs)
            if (npc.isAlive())
                sendNpcStatusTo(npc, "idle", "", Long.MAX_VALUE, player);
    }

    private static void sendNpcStatusTo(NpcHumanEntity npc, String state, String text, long endTick,
                                        net.minecraft.server.level.ServerPlayer player) {
        if (npc == null) return;
        // При подключении/сбросе не выдаём «idle» для ещё не задержанного изгнанного.
        if (isExiled(npc.getUUID()) && !isDetained(npc.getUUID())) return;
        if (isDetained(npc.getUUID()) && !"detained".equals(state)) {
            state = "detained";
            text = text == null || text.isBlank() ? "задержан" : text;
            endTick = Long.MAX_VALUE;
        }
        var profile = npcSpawner == null ? null : npcSpawner.profile(npc.getUUID());
        String name = profile != null ? profile.name() : npc.profileId();
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                new ru.detective.network.DetectivePayloads.NpcState(
                        npc.getUUID(), name, state, text == null ? "" : text, endTick));
    }

    public static boolean isChaseActive() {
        // Только чтение: volatile-зеркало фазы игры, обновляется в серверном потоке.
        // Безопасно вызывать из клиентского потока рендера: DetectiveGame не трогается напрямую.
        return cachedPhase == ru.detective.core.game.GamePhase.HUNT;
    }

    public static boolean isKiller(UUID entityId) {
        return npcSpawner != null && npcSpawner.isKiller(entityId);
    }

    /** Только серверный поток: трогает DetectiveGame. Клиенту — cachedPhase (см. isChaseActive). */
    public static boolean isLivingNpc(NpcHumanEntity npc) {
        return game != null && npc.isAlive() && game.snapshot().aliveNpcIds().contains(npc.profileId());
    }

    public static net.minecraft.world.entity.Entity huntPrey(UUID killerId) {
        if (game == null || game.snapshot().phase() != ru.detective.core.game.GamePhase.HUNT) return null;
        UUID preyId = huntPrey.get(killerId);
        if (preyId == null) return null;
        var player = gameServer == null ? null : gameServer.getPlayerList().getPlayer(preyId);
        if (player != null && game.isLivingInvestigator(player.getUUID())) return player;
        return spawnedNpcs.stream().filter(npc -> npc.getUUID().equals(preyId) && isLivingNpc(npc)).findFirst().orElse(null);
    }

    public static boolean isExiled(java.util.UUID id) { return exiledNpcs.contains(id); }
    public static boolean isDetained(java.util.UUID id) { return detainedNpcs.contains(id); }

    /** Охота идёт только за игроками, когда убийца был ИЗБРАН (huntIsRevenge). */
    private static boolean killerAccused() {
        return game != null && game.huntIsRevenge() && appliedAccusationTarget != null
                && appliedAccusationTarget.equals(game.adminKillerNpcId());
    }

    /** Побег убийцы активен ограниченное время после убийства. */
    public static boolean isKillerEscapeActive() {
        return gameServer != null && gameServer.overworld() != null
                && gameServer.overworld().getGameTime() < killerEscapeUntilTick;
    }

    public static net.minecraft.core.BlockPos killerEscapeSlot(NpcHumanEntity npc) {
        return killerEscapeSlots.get(npc.getUUID());
    }

    private static void castKickVote(net.minecraft.server.MinecraftServer server,
                                     net.minecraft.server.level.ServerPlayer player, String npcId) {
        if (game == null || game.snapshot().phase() != ru.detective.core.game.GamePhase.ACCUSATION)
            throw new IllegalStateException("Голосование за исключение доступно во время активного дела");
        if (!game.isLivingInvestigator(player.getUUID())) throw new IllegalStateException("Голосовать может только живой следователь");
        if (!game.snapshot().aliveNpcIds().contains(npcId)) throw new IllegalArgumentException("Этот NPC уже выбыл или не участвует в деле");
        // Авторитетный голос в ядре: без него единогласный GUI-голос никогда не
        // приводил к изгнанию и игра уходила в охоту по таймауту.
        game.vote(player.getUUID(), npcId);
        kickVotes.put(player.getUUID(), npcId);
        String note = "Голос за исключение " + npcProfiles.stream().filter(profile -> profile.id().equals(npcId))
                .map(NpcProfile::name).findFirst().orElse(npcId);
        recordCaseNote(player, note);
        // Сразу публикуем новый счётчик; обычный тик тоже следит за изменениями.
        refreshKickVotes(server);
    }

    /**
     * Один раз на входе в MEETING: чистим чужие состояния и раздаём уникальные
     * точки в главном зале. Саму навигацию ведёт GatherMeetingGoal (приоритет 0).
     */
    private static void prepareMeeting(GameSnapshot snapshot) {
        if (meetingPreparedEpoch == snapshot.epoch()) return;
        meetingPreparedEpoch = snapshot.epoch();

        // Чистка парных встреч: назначения снимаются у всех, активная пара
        // отменяется, чтобы NpcDateGoal не мешал сбору.
        meetingScheduler.reset();

        hallSlots.clear();
        for (NpcHumanEntity npc : spawnedNpcs) {
            if (!npc.isAlive() || npc.isDeadPose() || !isLivingNpc(npc)) continue;
            npc.clearDateAssignment();
            npc.getNavigation().stop();
            // Реакция на труп не должна уводить NPC прочь от сбора.
            // Реакции на трупы НЕ сбрасываем на сборе: бот должен отреагировать
            // на каждый труп ровно один раз за весь раунд.
            npc.setCorpseFound(false);
        }

        MansionRoom hall = MansionRoom.all().stream().filter(r -> r.id().equals("great_hall")).findFirst().orElse(null);
        var level = gameServer == null ? null : gameServer.overworld();
        if (hall == null || level == null) return;
        var targets = new java.util.ArrayList<net.minecraft.core.BlockPos>();
        // Боты стягиваются строго к центру зала и встают по кругу радиуса 3.
        for (var pos : ru.detective.runtime.MeetingCircle.positions(hall)) {
            if (MansionNavigation.isClearStandPosition(pos, level)) targets.add(pos);
        }
        if (targets.isEmpty()) return;
        // Раздаём только те точки, до которых ванильный A* реально дойдёт.
        // Занятые точки исключаем, чтобы NPC не сходились в одну клетку.
        java.util.Set<net.minecraft.core.BlockPos> taken = new java.util.HashSet<>();
        for (NpcHumanEntity npc : spawnedNpcs) {
            if (!npc.isAlive() || npc.isDeadPose() || !isLivingNpc(npc)) continue;
            net.minecraft.core.BlockPos slot = null;
            for (net.minecraft.core.BlockPos candidate : targets) {
                if (taken.contains(candidate)) continue;
                if (MansionNavigation.isReachableStandPosition(npc, candidate)) {
                    slot = candidate;
                    break;
                }
            }
            // Если ни одна точка в зале недостижима (например, NPC застрял),
            // оставляем любую свободную — Goal попробует дойти и только затем
            // применит крайнюю меру (телепорт).
            if (slot == null) {
                for (net.minecraft.core.BlockPos candidate : targets) {
                    if (!taken.contains(candidate)) { slot = candidate; break; }
                }
            }
            if (slot == null) break;
            taken.add(slot);
            hallSlots.put(npc.getId(), slot);
        }
    }

    /** Слот NPC в зале, назначенный на входе в фазу MEETING. */
    public static net.minecraft.core.BlockPos hallSlotFor(NpcHumanEntity npc) {
        return hallSlots.get(npc.getId());
    }

    /**
     * Во время охоты все боты (кроме убийцы) постоянно меняют комнаты.
     * Также сохраняем разбегание в последние 5 с голосования.
     */
    public static boolean isFleeWindow(GameSnapshot snapshot) {
        // Сразу после голосования (изгнание / «не смогли определиться» / охота)
        // боты получают цели и расходятся по комнатам.
        return switch (snapshot.phase()) {
            // В PUNISHMENT остальные разбегаются СРАЗУ — пока изгнанный идёт в спальню.
            case PUNISHMENT, NO_DECISION, HUNT -> true;
            case ACCUSATION -> game != null
                    && game.rules().accusationTimeoutSeconds() - snapshot.phaseElapsedSeconds() <= 5;
            default -> false;
        };
    }

    /** Раз в ~4 с перетасовываем комнаты, чтобы боты во время охоты не стояли на месте. */
    private static void prepareFlee(GameSnapshot snapshot) {
        long now = gameServer == null || gameServer.overworld() == null ? 0 : gameServer.overworld().getGameTime();
        if (fleePrepared && now < nextFleeShuffleTick && !fleeForced) return;
        fleePrepared = true;
        fleeForced = false;
        nextFleeShuffleTick = now + 20L * 4L;
        fleeSlots.clear();

        var level = gameServer == null ? null : gameServer.overworld();
        if (level == null) return;
        // Перемешиваем комнаты, затем назначаем NPC в разные из них.
        var rooms = new java.util.ArrayList<>(MansionRoom.all().stream()
                .filter(room -> !room.id().equals("garden")
                        && !room.id().startsWith("stair")
                        && !room.id().equals("upper_landing")
                        && level.hasChunkAt(new net.minecraft.core.BlockPos(room.centerX(), room.centerY(), room.centerZ())))
                .toList());
        java.util.Collections.shuffle(rooms, java.util.concurrent.ThreadLocalRandom.current());
        int i = 0;
        var shuffledNpcs = new java.util.ArrayList<>(spawnedNpcs.stream()
                .filter(npc -> npc.isAlive() && !npc.isDeadPose() && isLivingNpc(npc)
                        && (npcSpawner == null || !npcSpawner.isKiller(npc.getUUID()))).toList());
        java.util.Collections.shuffle(shuffledNpcs, java.util.concurrent.ThreadLocalRandom.current());
        for (NpcHumanEntity npc : shuffledNpcs) {
            if (rooms.isEmpty()) break;
            MansionRoom room = rooms.get(i % rooms.size());
            net.minecraft.core.BlockPos slot = randomClearSlot(room, level);
            if (slot == null) continue;
            fleeSlots.put(npc.getId(), slot);
            i++;
        }
    }

    /** Случайная проходимая точка внутри комнаты. */
    private static net.minecraft.core.BlockPos randomClearSlot(MansionRoom room, ServerLevel level) {
        for (int attempt = 0; attempt < 24; attempt++) {
            int x = room.minX() + java.util.concurrent.ThreadLocalRandom.current().nextInt(room.maxX() - room.minX() + 1);
            int z = room.minZ() + java.util.concurrent.ThreadLocalRandom.current().nextInt(room.maxZ() - room.minZ() + 1);
            for (int y = room.minBlockY(); y <= room.maxBlockY(); y++) {
                var pos = new net.minecraft.core.BlockPos(x, y, z);
                if (MansionNavigation.isClearStandPosition(pos, level)) return pos;
            }
        }
        return null;
    }

    /** Точка разбегания для NPC в последние 5 секунд голосования. */
    public static net.minecraft.core.BlockPos fleeSlotFor(NpcHumanEntity npc) {
        return fleeSlots.get(npc.getId());
    }

    /** True, если к NPC подошёл убийца — жертва перестаёт разбегаться. */
    public static boolean isHunterNear(NpcHumanEntity npc, double radius) {
        return spawnedNpcs.stream().anyMatch(other -> other != npc && other.isAlive()
                && isKiller(other.getUUID()) && other.distanceToSqr(npc) <= radius * radius);
    }

    private static void clearFleeState() {
        fleePrepared = false;
        fleeForced = false;
        nextFleeShuffleTick = 0;
        fleeSlots.clear();
    }

    /**
     * Фаза наказания: изгнанный невиновный заперт в спальне и упрекает игроков.
     * Телепорт — один раз на входе в фазу; реплики — каждые 5 секунд в радиусе
     * на том же этаже.
     */
    private static void updatePunishment(net.minecraft.server.MinecraftServer server, GameSnapshot snapshot) {
        if (snapshot.phase() != ru.detective.core.game.GamePhase.PUNISHMENT) {
            if (punishmentPreparedEpoch != -1) clearPunishmentState();
            return;
        }
        if (punishmentPreparedEpoch != snapshot.epoch()) {
            punishmentPreparedEpoch = snapshot.epoch();
            punishExiled(server);
            nextPunishmentLineTick = server.overworld().getGameTime() + 20L;
            punishmentLineIndex = 0;
        }
        long now = server.overworld().getGameTime();
        if (now < nextPunishmentLineTick) return;
        nextPunishmentLineTick = now + 20 * 5L;
        for (var entry : punishedNpcRooms.entrySet()) {
            NpcHumanEntity npc = spawnedNpcs.stream()
                    .filter(n -> n.getUUID().equals(entry.getKey())).findFirst().orElse(null);
            if (npc == null || !npc.isAlive()) continue;
            // В пути изгнанный молчит: все реплики — только после статуса detained.
            if (!isDetained(npc.getUUID())) continue;
            String line = PUNISHMENT_LINES[punishmentLineIndex % PUNISHMENT_LINES.length];
            for (net.minecraft.server.level.ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.level() != npc.level() || !game.isLivingInvestigator(player.getUUID())) continue;
                if (Math.abs(player.getY() - npc.getY()) > 2.25 || player.distanceToSqr(npc) > 12 * 12) continue;
                sendRelationshipChat(server, player, npc,
                        npc.getCustomName() == null ? npc.profileId() : npc.getCustomName().getString(), line);
            }
            // Статус остаётся «задержан» (не перезаписываем на punishment):
            // реплика видна, но табличка не мигает.
            broadcastNpcStatus(npc, "detained", line, Long.MAX_VALUE);
        }
        punishmentLineIndex++;
    }

    /** Куда должен дойти изгнанный бот (спальня 2). */
    public static net.minecraft.core.BlockPos exileDestination(NpcHumanEntity npc) {
        return exileDestinations.get(npc.getUUID());
    }

    /** Спальня, куда уходит изгнанный бот (координаты — в MansionRoom). */
    private static final String EXILE_ROOM_ID = "bedroom_2";

    /** Изгнанный бот идёт в спальню 2 обычной навигацией и остаётся там неуязвимым. */
    private static void punishExiled(net.minecraft.server.MinecraftServer server) {
        // Место назначения выдаём сразу (бот должен идти), но статус «задержанный»
        // и неуязвимость проставятся только в onExileArrived() по прибытии.
        punishedNpcRooms.clear();
        MansionRoom bedroom = MansionRoom.all().stream()
                .filter(r -> r.id().equals(EXILE_ROOM_ID)).findFirst().orElse(null);
        if (bedroom == null) return;
        var level = gameServer == null ? null : gameServer.overworld();
        for (NpcHumanEntity npc : spawnedNpcs) {
            if (!npc.isAlive() || npc.isDeadPose() || exiledNpcs.contains(npc.getUUID())) continue;
            if (game.isNpcAlive(npc.profileId())) continue; // изгнанные уже удалены из aliveNpcIds
            net.minecraft.core.BlockPos slot = level == null ? null
                    : MansionNavigation.nearestReachableStand(npc, bedroom, level).orElse(null);
            if (slot == null) slot = new net.minecraft.core.BlockPos(bedroom.centerX(), bedroom.minBlockY(), bedroom.centerZ());
            exileDestinations.put(npc.getUUID(), slot);
            punishedNpcRooms.put(npc.getUUID(), slot);
            // Без временной защиты тиковый removeIf удалит изгнанного в пути
            // (его уже нет в aliveNpcIds), поэтому до двери он не дойдёт.
            exiledNpcs.add(npc.getUUID());
        }
    }

    private static void clearPunishmentState() {
        punishmentPreparedEpoch = -1;
        punishedNpcRooms.clear();
        exileDestinations.clear();
        punishmentLineIndex = 0;
        nextPunishmentLineTick = 0;
    }

    /** Сброс состояния сбора при выходе из MEETING и при старте нового раунда. */
    private static void clearMeetingState() {
        meetingPreparedEpoch = -1;
        hallSlots.clear();
    }

    private static void recordCaseNote(net.minecraft.server.level.ServerPlayer player, String text) {
        if (game == null) return;
        String previous = caseNotes.put(player.getUUID(), text);
        if (!text.equals(previous)) game.recordPublicEvent("TESTIMONY", "player:" + player.getUUID(),
                player.getGameProfile().name() + ": " + text);
        if (sync != null && gameServer != null) sync.tick(gameServer, game);
    }

    public static DetectivePayloads.KickVotes currentKickVotes() {
        var snapshot = game == null ? null : game.snapshot();
        if (snapshot == null) return new DetectivePayloads.KickVotes(0, List.of(), List.of());
        List<String> ids = npcProfiles.stream().filter(p -> snapshot.aliveNpcIds().contains(p.id()))
                .map(NpcProfile::id).toList();
        // Счётчики имеет смысл показывать только пока голоса можно подавать.
        boolean active = snapshot.phase() == ru.detective.core.game.GamePhase.INVESTIGATION
                || snapshot.phase() == ru.detective.core.game.GamePhase.ACCUSATION;
        List<Integer> counts = active
                ? ids.stream().map(id -> (int) kickVotes.values().stream().filter(id::equals).count()).toList()
                : ids.stream().map(id -> 0).toList();
        return new DetectivePayloads.KickVotes(snapshot.epoch(), ids, counts);
    }

    private static void broadcastKickVotes(net.minecraft.server.MinecraftServer server) {
        broadcastKickVotes(server, false);
    }

    private static void broadcastKickVotes(net.minecraft.server.MinecraftServer server, boolean force) {
        var packet = currentKickVotes();
        if (!force && packet.equals(lastBroadcastKickVotes)) return;
        lastBroadcastKickVotes = packet;
        for (var player : server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, packet);
    }

    /** Рассылает голоса при каждом изменении состояния, а не только при смене эпохи. */
    private static void refreshKickVotes(net.minecraft.server.MinecraftServer server) {
        broadcastKickVotes(server);
    }

    public static void startRound(net.minecraft.server.MinecraftServer server) {
        if (game == null || game.snapshot().phase() != ru.detective.core.game.GamePhase.LOBBY)
            throw new IllegalStateException("Сейчас нельзя начать новую партию");
        List<net.minecraft.server.level.ServerPlayer> players = server.getPlayerList().getPlayers().stream()
                .filter(p -> !p.isSpectator()).toList();
        if (players.size() != 2) throw new IllegalStateException("Для старта нужны ровно два игрока-следователя");
        if (npcProfiles.size() < config.npcCount()) throw new IllegalStateException("В npcs.json недостаточно профилей NPC");
        List<NpcProfile> roster = List.copyOf(npcProfiles.subList(0, config.npcCount()));
        if (!roster.getFirst().id().startsWith("npc_")) throw new IllegalStateException("ID профиля не подходит для состава дела");
        String killer = roster.get(ThreadLocalRandom.current().nextInt(roster.size())).id();
        if (!(players.getFirst().level() instanceof ServerLevel level)) throw new IllegalStateException("Не удалось определить уровень игроков");
        if (players.stream().anyMatch(p -> p.level() != level)) throw new IllegalStateException("Оба следователя должны быть в одном измерении");
        try {
            spawnedNpcs = new java.util.ArrayList<>(npcSpawner.spawn(level, players, roster, killer));
            List<String> ids = roster.stream().map(NpcProfile::id).toList();
            game.start(players.stream().map(p -> p.getUUID()).toList(), ids, killer);
            activeCase = new CaseGenerator().create(roster, ids, killer);
            initializeHuntPrey(server, spawnedNpcs);
            game.ready();
            broadcastAllNpcNames(server);
            // По лору обход — это охота: до первого убийства жильцы доброжелательны,
            // криминальные зацепки появляются в журнале только после трупа.
            for (CaseFile.Fact testimony : activeCase.investigationFacts()) {
                String id = testimony.id();
                if (id.startsWith("public:crime") || id.startsWith("public:lead:")
                        || id.startsWith("case:event") || id.startsWith("case:time")) continue;
                game.recordPublicEvent("TESTIMONY", id, testimony.text());
            }
            LOGGER.info("Сформировано дело {}; killer скрыт; NPC={}", activeCase.id(), spawnedNpcs.size());
        } catch (RuntimeException failure) {
            resetRoundState();
            if (game.snapshot().phase() != ru.detective.core.game.GamePhase.LOBBY) game.stop();
            throw failure;
        }
    }

    private static void initializeHuntPrey(net.minecraft.server.MinecraftServer server, List<NpcHumanEntity> npcs) {
        huntPrey.clear();
        huntPreyLockedAt.clear();
        NpcHumanEntity killer = npcs.stream().filter(NpcHumanEntity::isAlive)
                .filter(npc -> npcSpawner != null && npcSpawner.isKiller(npc.getUUID())).findFirst().orElse(null);
        if (killer == null) return;
        net.minecraft.world.entity.Entity target = npcs.stream()
                .filter(npc -> npc.isAlive() && !npcSpawner.isKiller(npc.getUUID()))
                .filter(npc -> game.snapshot().aliveNpcIds().contains(npc.profileId()))
                .filter(npc -> npc.level() == killer.level())
                .filter(npc -> sameFloor(killer, npc))
                .min(java.util.Comparator.comparingDouble(killer::distanceToSqr)).orElse(null);
        if (target == null) target = server.getPlayerList().getPlayers().stream()
                .filter(player -> game.isLivingInvestigator(player.getUUID()) && player.level() == killer.level())
                .min(java.util.Comparator.comparingDouble(killer::distanceToSqr)).orElse(null);
        if (target != null) huntPrey.put(killer.getUUID(), target.getUUID());
        huntPreyLockedAt.put(killer.getUUID(), server.overworld().getGameTime());
    }

    private static void updateHunt(net.minecraft.server.MinecraftServer server, GameSnapshot snapshot) {
        if (snapshot.phase() != ru.detective.core.game.GamePhase.HUNT) {
            // Очистка охотничьего состояния — идемпотентна и выполняется каждый тик.
            // Голоса сюда не относятся: они живут до смены эпохи раунда и очищаются
            // только в resetRoundState(), иначе мигают на экране голосования.
            huntTarget = null; huntContactSinceNanos = 0; huntEndNanos = 0;
            huntEndResolutionPending = false;
            huntPhaseEpoch = -1;
                huntPrey.clear();
            huntPreyLockedAt.clear();
            return;
        }
        NpcHumanEntity killer = spawnedNpcs.stream().filter(NpcHumanEntity::isAlive)
                .filter(npc -> npcSpawner != null && npcSpawner.isKiller(npc.getUUID())).findFirst().orElse(null);
        if (killer != null) {
            if (huntPhaseEpoch != snapshot.epoch()) {
                // NpcSpawner делает всех NPC неуязвимыми; на охоте убийцу можно ударить ножом.
                killer.setInvulnerable(false);
            }
            lockOrRefreshPrey(server, killer);
        }
        // Контактное убийство проверяется каждый тик, пока не исчерпан бюджет.
        // Раньше epoch-гейт разрешал проверку только в первый тик охоты, когда
        // убийца ещё далеко, поэтому бот stand с ножом и никогда не убивал.
        if (killer != null && snapshot.huntBudgetUsed() < snapshot.huntBudget()) {
            var prey = huntPrey(killer.getUUID());
            // Убийство — только при реальном контакте: KillerHuntGoal бьёт ножом
            // на дистанции ≤1.8; именно этот удар и есть повод смерти и смены фазы.
            if (!killerAccused() && prey instanceof NpcHumanEntity victim && victim.level() == killer.level()) {
                // Нож обязан быть в руке, но НЕ гейтим на swungRecently:
                // если Goal на тик неактивна, контакт всё равно убивает.
                double d2 = victim.distanceToSqr(killer);
                if (sameFloor(killer, victim) && d2 <= 2.0 * 2.0
                        // На дистанции ≤1.5 не требуем LOS: тонкие коллайдеры
                        // модпака (стекло, перила, край стола) блокировали удар.
                        && (d2 <= 1.5 * 1.5 || MansionNavigation.hasClearView(killer, victim)))
                    resolveNpcHunt(server, victim);
            }
        }
        if (killer == null) return;
        var prey = huntPrey(killer.getUUID());
        if (!(prey instanceof net.minecraft.server.level.ServerPlayer target)
                || target.level() != killer.level() || target.distanceToSqr(killer) > 9
                || !MansionNavigation.hasClearView(killer, target)) {
            huntTarget = null; huntContactSinceNanos = 0; return;
        }
        if (!target.getUUID().equals(huntTarget)) { huntTarget = target.getUUID(); huntContactSinceNanos = System.nanoTime(); return; }
        if (System.nanoTime() - huntContactSinceNanos >= java.time.Duration.ofSeconds(3).toNanos()) {
            try {
                game.captureInvestigator(target.getUUID());
                target.sendSystemMessage(net.minecraft.network.chat.Component.literal("Убийца схватил вас. Теперь вы призрак."));
            } catch (IllegalStateException ignored) { }
            huntTarget = null; huntContactSinceNanos = 0;
        }
    }

    /** Кладёт нож для охоты в центре кухни, если точка проходима. */
    private static void spawnHuntKnife(net.minecraft.server.MinecraftServer server) {
        ServerLevel level = server.overworld();
        MansionRoom kitchen = MansionRoom.all().stream().filter(r -> r.id().equals("kitchen")).findFirst().orElse(null);
        if (kitchen == null || level == null) return;
        net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(
                kitchen.centerX(), kitchen.minBlockY(), kitchen.centerZ());
        if (!MansionNavigation.isClearStandPosition(pos, level)) return;
        var knife = new net.minecraft.world.entity.item.ItemEntity(level,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                new net.minecraft.world.item.ItemStack(DetectiveItems.KITCHEN_KNIFE));
        level.addFreshEntity(knife);
    }

    private static void applyAccusationConsequences(net.minecraft.server.MinecraftServer server, GameSnapshot snapshot) {
        String target = appliedAccusationTarget;
        if (target == null) return;
        if (target.equals(game.adminKillerNpcId())) {
            // Убийца остаётся в мире как цель: без exiledNpcs тиковый removeIf
            // удалил бы его в ту же эпоху — из-за этого казалось, что он «пропадает».
            NpcHumanEntity killerEntity = spawnedNpcs.stream()
                    .filter(n -> game != null && isKiller(n.getUUID())).findFirst().orElse(null);
            if (killerEntity != null) {
                exiledNpcs.add(killerEntity.getUUID());
                // Повышенное здоровье: убийца выдерживает несколько ударов ножом.
                var max = killerEntity.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
                if (max != null) { max.setBaseValue(40.0); killerEntity.setHealth(40.0F); }
                killerEntity.setInvulnerable(false);
                killerEntity.sheatheKnife();
            }
            // Все боты уязвимы для ножа игрока: можно убрать и мирных, и убийцу.
            for (NpcHumanEntity npc : spawnedNpcs)
                if (npc.isAlive() && !npc.isDeadPose()) npc.setInvulnerable(false);
            // Охота только за игроками: старая NPC-жертва сбрасывается.
            huntPrey.clear();
            huntPreyLockedAt.clear();
            lockOrRefreshPrey(server, killerEntity);
            if (knifeSpawnEpoch != snapshot.epoch()) {
                knifeSpawnEpoch = snapshot.epoch();
                spawnHuntKnife(server);
            }
            for (var player : server.getPlayerList().getPlayers()) {
                if (!game.isLivingInvestigator(player.getUUID())) continue;
                // Нож выдаётся напрямую в инвентарь, чтобы его точно можно было
                // использовать; ItemEntity на кухне — дополнительно как подсказка.
                if (!player.getInventory().contains(new net.minecraft.world.item.ItemStack(DetectiveItems.KITCHEN_KNIFE)))
                    player.getInventory().add(new net.minecraft.world.item.ItemStack(DetectiveItems.KITCHEN_KNIFE));
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "Убийца в охоте! Нож у вас — убейте охотника, пока он не схватил вас!"));
            }
            return;
        }
        if (target.equals(DetectiveGame.ABSTAIN)) {
            // «Не смогли определиться»: 20 секунд чата + сразу раздаём цели боттам.
            if (gameServer != null) gameServer.getPlayerList().broadcastSystemMessage(
                    net.minecraft.network.chat.Component.literal("Игроки не смогли определиться с подозреваемым.."), false);
            fleeForced = true;
            prepareFlee(snapshot);
            return;
        }
        NpcHumanEntity victim = spawnedNpcs.stream().filter(n -> n.profileId().equals(target)).findFirst().orElse(null);
        if (victim != null) {
            // Не телепортируем изгнанного обратно в коридор: он уже в пути в спальню.
            victim.getNavigation().stop();
        }
        // Изгнанный идёт МОЛЧА. Реплики и разбег остальных — только после
        // статуса «задержан» (onExileArrived). Здесь лишь готовим точку пути.
    }

    /**
     * Первое убийство в охоте: с этого момента жильцы начинают говорить про
     * преступление. Криминальные зацепки публикуются в журнал один раз.
     */
    private static void revealCrimeFacts() {
        if (firstMurderHappened || activeCase == null || game == null) return;
        firstMurderHappened = true;
        for (CaseFile.Fact fact : activeCase.investigationFacts()) {
            String id = fact.id();
            if (id.startsWith("public:crime") || id.startsWith("public:lead:")
                    || id.startsWith("case:event") || id.startsWith("case:time"))
                game.recordPublicEvent("TESTIMONY", id, fact.text());
        }
    }

    /** Изгнанный дошёл до спальни: только теперь он «задержан» и начинает упрекать. */
    public static void onExileArrived(NpcHumanEntity npc) {
        if (game == null || gameServer == null) return;
        // Идемпотентно: sitDown() может выстрелить несколько раз.
        if (!detainedNpcs.add(npc.getUUID())) return;
        exiledNpcs.add(npc.getUUID());
        npc.setInvulnerable(true);
        // Отсчёт упреков — от факта прибытия, а не от входа в фазу.
        nextPunishmentLineTick = npc.level().getGameTime() + 20L;
        punishmentLineIndex = 0;
        broadcastNpcStatus(npc, "detained", "задержан", Long.MAX_VALUE);
        gameServer.getPlayerList().broadcastSystemMessage(
                net.minecraft.network.chat.Component.literal(
                        (npc.getCustomName() == null ? npc.profileId() : npc.getCustomName().getString())
                                + " заперся в спальне. Он задержан."), false);
        // По факту задержания остальные живые боты получают цели и разбегаются.
        var snap = game.snapshot();
        fleeForced = true;
        prepareFlee(snap);
    }

    private static void lockOrRefreshPrey(net.minecraft.server.MinecraftServer server, NpcHumanEntity killer) {
        long now = server.overworld().getGameTime();
        Long lastChoice = huntPreyLockedAt.get(killer.getUUID());
        UUID selected = huntPrey.get(killer.getUUID());
        // После обвинения убийцы охота идёт только за живыми следователями:
        // голоса и NPC-жертва больше не задают приоритет.
        boolean killerAccused = killerAccused();
        // selected считается валидным, только если huntPrey() реальноResolve
        // живую цель (мёртвый NPC/ушедший игрок — не валиден, перевыбираем сразу).
        boolean validSelection = selected != null && huntPrey(killer.getUUID()) != null;
        // Держим валидную цель 45 с БЕЗ гейта preferredTargetId: тот гейт
        // заставлял перевыбирать каждый тик и KillerHuntGoal стоял на месте.
        if (validSelection && now - (lastChoice == null ? now : lastChoice) < 20 * 45L) return;
        net.minecraft.world.entity.Entity prey = null;
        if (!killerAccused) {
            // МИРНЫЕ NPC — основной приоритет между голосованиями. Живой игрок
            // не должен блокировать выбор (раньше из-за этого охотник стоял).
            var peaceful = spawnedNpcs.stream()
                    .filter(NpcHumanEntity::isAlive)
                    .filter(npc -> !npcSpawner.isKiller(npc.getUUID()) && isLivingNpc(npc))
                    .filter(npc -> npc.level() == killer.level())
                    .toList();
            // Сначала тот же этаж, затем (fallback) любой этаж — путь по лестницам
            // умеет MansionPathfinder. Без MansionRoom.at: NPC в коридоре/на
            // лестнице тоже должен быть целью.
            prey = peaceful.stream().filter(npc -> sameFloor(killer, npc))
                    .min(java.util.Comparator.comparingDouble(killer::distanceToSqr)).orElse(null);
            if (prey == null) prey = peaceful.stream()
                    .min(java.util.Comparator.comparingDouble(killer::distanceToSqr)).orElse(null);
        }
        if (prey == null) {
            prey = server.getPlayerList().getPlayers().stream()
                    .filter(player -> game.isLivingInvestigator(player.getUUID()) && player.level() == killer.level())
                    .min(java.util.Comparator.comparingDouble(killer::distanceToSqr)).orElse(null);
        }
        // Ранее выбранная NPC-жертва могла оставаться неуязвимой (все NPC
        // спавнятся с invulnerable=true), поэтому lethal damage до неё не
        // доходил. Возвращаемый флаг предыдущей цели восстанавливаем, а новую
        // цель делаем уязвимой на время охоты.
        UUID previous = huntPrey.get(killer.getUUID());
        if (previous != null) {
            spawnedNpcs.stream().filter(n -> n.getUUID().equals(previous))
                    .forEach(n -> n.setInvulnerable(killerAccused()));
        }
        huntPrey.remove(killer.getUUID());
        if (prey != null) {
            huntPrey.put(killer.getUUID(), prey.getUUID());
            if (prey instanceof NpcHumanEntity victim) victim.setInvulnerable(false);
        }
        huntPreyLockedAt.put(killer.getUUID(), now);
    }

    /** Прячет нож убийцы через ~1 с после удара. */
    private static void updateKillerKnifeHide(net.minecraft.server.MinecraftServer server) {
        if (killerKnifeHideTick <= 0 || server.overworld() == null) return;
        if (server.overworld().getGameTime() < killerKnifeHideTick) return;
        killerKnifeHideTick = 0;
        for (NpcHumanEntity npc : spawnedNpcs)
            if (npc.isAlive() && isKiller(npc.getUUID())) npc.sheatheKnife();
    }

    /** Разрешает устранение NPC охотой в живом мире до смены фазы игры. */
    private static void updateHuntEnd(net.minecraft.server.MinecraftServer server) {
        if (game == null) return;
        var snapshot = game.snapshot();
        long now = System.nanoTime();
        if (snapshot.phase() != ru.detective.core.game.GamePhase.HUNT) {
            huntEndNanos = 0;
            huntEndResolutionPending = false;
            huntPhaseEpoch = -1;
            return;
        }
        // Чейз после обвинения убийцы не имеет таймера: только смерть охотника
        // или гибель обоих следователей завершает игру (см. DetectiveGame).
        if (game.huntIsRevenge()) return;
        if (huntPhaseEpoch != snapshot.epoch()) {
            huntPhaseEpoch = snapshot.epoch();
            huntEndNanos = now + Math.max(0, java.time.Duration.ofSeconds(game.rules().huntSeconds()).toNanos()
                    - java.time.Duration.ofSeconds(snapshot.phaseElapsedSeconds()).toNanos());
            huntEndResolutionPending = false;
        }
        if (huntEndResolutionPending) return;
        if (now < huntEndNanos) return;
        // По истечении таймера охота завершается САМА по себе — без принудительного
        // убийства. Смерть бота/игрока — единственный повод досрочного перехода,
        // и она фиксируется только в updateHunt() при реальном контакте убийцы с жертвой.
        huntEndResolutionPending = true;
    }

    private static void resolveNpcHunt(net.minecraft.server.MinecraftServer server, NpcHumanEntity victim) {
        NpcHumanEntity killer = spawnedNpcs.stream()
                .filter(npc -> npcSpawner != null && npcSpawner.isKiller(npc.getUUID()))
                .findFirst().orElse(null);
        if (!game.killNpcDuringHunt(victim.profileId())) return;
        revealCrimeFacts();
        if (killer != null) {
            // Удар ножом: нож уже в руке (достат за ~1 с до контакта). После
            // убийства держим его ещё ~1 с, затем прячем по таймеру.
            killer.drawKnifeForHunt();
            killer.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            killerKnifeHideTick = killer.level().getGameTime() + 20L;
            // Убийца убегает в случайную комнату в течение 5 секунд после убийства.
            if (victim.level() instanceof ServerLevel level) {
                var rooms = new java.util.ArrayList<>(MansionRoom.all().stream()
                        .filter(r -> !r.id().equals("garden") && !r.id().startsWith("stair")
                                && !r.id().equals("upper_landing")).toList());
                java.util.Collections.shuffle(rooms, java.util.concurrent.ThreadLocalRandom.current());
                for (MansionRoom room : rooms) {
                    net.minecraft.core.BlockPos slot = randomClearSlot(room, level);
                    if (slot != null) { killerEscapeSlots.put(killer.getUUID(), slot); break; }
                }
                killerEscapeUntilTick = level.getGameTime() + 20L * 5L;
            }
        }
        MansionRoom.at(victim.getX(), victim.getY(), victim.getZ()).ifPresentOrElse(room ->
                        game.recordNpcKillLocation(victim.profileId(), room.inRoom(), victim.blockPosition().getX(),
                                victim.blockPosition().getY(), victim.blockPosition().getZ()),
                () -> game.recordNpcKillLocation(victim.profileId(), "особняке",
                        victim.blockPosition().getX(), victim.blockPosition().getY(), victim.blockPosition().getZ()));
        victim.setDeadPose(true);
        // Дополнительно кладём модель ванильной позой SLEEPING: даже если кастомный
        // deadModel по какой-то причине не прорисуется, труп будет лежать, а не стоять.
        victim.setPose(net.minecraft.world.entity.Pose.SLEEPING);
        victim.setNoAi(true);
        victim.setInvulnerable(true);
        victim.setSilent(true);
        victim.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        victim.getNavigation().stop();
        broadcastMurder(server, victim);
        // Свидетели: кто реально видел убийство (в радиусе и с прямой видимостью).
        // Имя убийцы в факт не пишем — личность остаётся скрытой.
        String room = MansionRoom.at(victim.getX(), victim.getY(), victim.getZ())
                .map(MansionRoom::inRoom).orElse("в особняке");
        for (NpcHumanEntity witness : spawnedNpcs) {
            if (!witness.isAlive() || witness.isDeadPose() || witness.getUUID().equals(victim.getUUID())) continue;
            if (killer != null && witness.getUUID().equals(killer.getUUID())) continue;
            if (!game.isNpcAlive(witness.profileId())) continue;
            if (sameFloor(witness, victim) && witness.distanceToSqr(victim) <= 16 * 16
                    && MansionNavigation.hasClearView(witness, victim)) {
                String wname = npcSpawner != null && npcSpawner.profile(witness.getUUID()) != null
                        ? npcSpawner.profile(witness.getUUID()).name() : witness.profileId();
                game.recordPublicEvent("WITNESS", witness.profileId(),
                        wname + " видел(а) убийство " + room + ".");
            }
        }
        // В чейзе после обвинения убийцы охота НЕ завершается убийством NPC —
        // она идёт до тех пор, пока игроки не добьют охотника или не погибнут.
        if (!game.huntIsRevenge()) game.finishHuntEarly();
        if (sync != null) sync.tick(server, game);
    }

    /** Этажи особняка разделены вертикальным интервалом; лестницы остаются проходимыми. */
    private static boolean sameFloor(NpcHumanEntity first, NpcHumanEntity second) {
        return Math.abs(first.getY() - second.getY()) <= 2.25;
    }

    private static void broadcastMurder(net.minecraft.server.MinecraftServer server, NpcHumanEntity victim) {
        String room = MansionRoom.at(victim.getX(), victim.getY(), victim.getZ())
                .map(MansionRoom::inRoom).orElse("особняке");
        game.recordPublicEvent("CLUE_FOUND", "case:crime",
                "В доме произошло преступление. Тело найдено: " + room + ".");
    }

    /** Ближайший труп на том же этаже в радиусе (источник истины — isDeadPose). */
    public static NpcHumanEntity nearestCorpse(NpcHumanEntity npc, double radius) {
        if (game == null || npc.level().isClientSide()) return null;
        var level = (ServerLevel) npc.level();
        return level.getEntitiesOfClass(NpcHumanEntity.class,
                        npc.getBoundingBox().inflate(radius, 6, radius),
                        found -> found != npc && found.isDeadPose())
                .stream()
                .filter(found -> MansionRoom.at(found.getX(), found.getY(), found.getZ()).isPresent())
                .filter(found -> sameFloor(npc, found))
                .min(java.util.Comparator.comparingDouble(npc::distanceToSqr))
                .orElse(null);
    }

    /** Регистрирует реакцию бота на конкретный труп ровно один раз. */
    public static boolean markCorpseReaction(java.util.UUID finderId, java.util.UUID corpseId) {
        return corpseReactions.add(finderId + ":" + corpseId);
    }
    public static boolean hasReactedToCorpse(java.util.UUID finderId, java.util.UUID corpseId) {
        return corpseReactions.contains(finderId + ":" + corpseId);
    }

    /** Вскрик NPC, заметившего труп: табличка, чат наблюдателям и голос через TTS. */
    public static void onCorpseFound(NpcHumanEntity finder, NpcHumanEntity corpse) {
        if (game == null || gameServer == null) return;
        long now = finder.level().getGameTime();
        String room = MansionRoom.at(corpse.getX(), corpse.getY(), corpse.getZ())
                .map(MansionRoom::inRoom).orElse("особняке");
        String finderName = finder.getCustomName() == null
                ? finder.profileId() : finder.getCustomName().getString();
        var profile = npcSpawner == null ? null : npcSpawner.profile(finder.getUUID());

        gameServer.getPlayerList().broadcastSystemMessage(
                net.minecraft.network.chat.Component.literal(finderName + " нашёл труп в " + room + "!"), false);

        var cry = ru.detective.core.npc.CorpseExclamations.pick(finder.profileId());
        finder.setCorpseFound(true);
        finder.showCorpseFound();
        broadcastNpcStatus(finder, "corpse", cry.text(), now + 20L * 5L);

        var listeners = gameServer.getPlayerList().getPlayers().stream()
                .filter(p -> game.isLivingInvestigator(p.getUUID()) && p.level() == finder.level()
                        && p.distanceToSqr(finder) <= 12 * 12)
                .toList();
        for (var viewer : listeners) sendRelationshipChat(gameServer, viewer, finder, finderName, cry.text());

        if (ttsPlayback != null && profile != null) {
            ttsPlayback.speakSentences(finder, java.util.List.of(cry.text()), profile.speaker(),
                    java.util.List.of(cry.emotion()), listeners);
        }
    }

    private static void updateRelationshipScenes(net.minecraft.server.MinecraftServer server, GameSnapshot snapshot) {
        if (snapshot.phase() != ru.detective.core.game.GamePhase.INVESTIGATION) return;
        NpcHumanEntity killer = spawnedNpcs.stream().filter(NpcHumanEntity::isAlive)
                .filter(npc -> npcSpawner != null && npcSpawner.isKiller(npc.getUUID())).findFirst().orElse(null);
        if (killer != null) {
            lockOrRefreshPrey(server, killer);
        }
        long now = server.overworld().getGameTime();
        ambientCooldowns.entrySet().removeIf(entry -> entry.getValue() <= now);
        var players = server.getPlayerList().getPlayers().stream()
                .filter(player -> game.isLivingInvestigator(player.getUUID())).toList();
        var profileById = npcProfiles.stream().collect(java.util.stream.Collectors.toMap(NpcProfile::id, p -> p));
        for (int i = 0; i < spawnedNpcs.size(); i++) {
            NpcHumanEntity first = spawnedNpcs.get(i);
            if (!first.isAlive()) continue;
            NpcProfile firstProfile = profileById.get(first.profileId());
            if (firstProfile == null) continue;
            for (int j = i + 1; j < spawnedNpcs.size(); j++) {
                NpcHumanEntity second = spawnedNpcs.get(j);
                if (!second.isAlive() || first.level() != second.level()) continue;
                NpcProfile secondProfile = profileById.get(second.profileId());
                if (secondProfile == null) continue;
                RelationshipScene scene = RelationshipScene.between(firstProfile, secondProfile);
                if (scene == null) continue;
                // Детерминированное поведение близости; без обращений к модели и TTS за тик.
                if (first.distanceToSqr(second) > 256 || !MansionNavigation.hasClearView(first, second)) continue;
                var observer = players.stream().filter(p -> p.level() == first.level()
                                && p.distanceToSqr(first) <= 12 * 12 && p.hasLineOfSight(first)
                                && p.distanceToSqr(second) <= 12 * 12 && p.hasLineOfSight(second))
                        .findFirst().orElse(null);
                UUID sceneId = relationshipSceneId(first.getUUID(), second.getUUID());
                if (ambientCooldowns.containsKey(sceneId)) continue;
                RelationshipSpeech speech = playRelationshipScene(
                        first, second, firstProfile, secondProfile, now + 20 * 10L);
                ambientCooldowns.put(sceneId, server.overworld().getGameTime() + 20 * 10L);
                NpcHumanEntity speakingNpc = speech.speaker();
                NpcHumanEntity answeringNpc = speech.answerer();
                String speakerName = speech.speakerName();
                String observerName = speech.answererName();
                RelationshipEvent event = speech.event();
                // Осмысленная пара «реплика → ответ» в общий чат наблюдателю по радиусу.
                if (observer != null) {
                    sendRelationshipChat(server, observer, speakingNpc, speakerName, event.text());
                    sendRelationshipChat(server, observer, answeringNpc, observerName, event.reply());
                }
            }
        }
    }

    /**
     * Завершение запланированной встречи: NPC сошлись в одной комнате и меняют
     * репутацию друг друга, даже если рядом нет игрока-наблюдателя.
     */
    public static void completeNpcMeeting(NpcHumanEntity first, NpcHumanEntity second) {
        if (game == null || npcProfiles.isEmpty()) return;
        NpcProfile firstProfile = npcProfiles.stream()
                .filter(p -> p.id().equals(first.profileId())).findFirst().orElse(null);
        NpcProfile secondProfile = npcProfiles.stream()
                .filter(p -> p.id().equals(second.profileId())).findFirst().orElse(null);
        if (firstProfile == null || secondProfile == null) return;

        RelationshipSpeech speech = playRelationshipScene(
                first, second, firstProfile, secondProfile, first.level().getGameTime() + 20 * 10L);

        // Осмысленная пара «реплика → ответ» в общий чат каждому живому следователю, который видит пару.
        net.minecraft.server.MinecraftServer server = gameServer;
        if (server == null) return;
        for (net.minecraft.server.level.ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (viewer.level() != first.level() || !game.isLivingInvestigator(viewer.getUUID())) continue;
            sendRelationshipChat(server, viewer, speech.speaker(), speech.speakerName(), speech.event().text());
            sendRelationshipChat(server, viewer, speech.answerer(), speech.answererName(), speech.event().reply());
        }
    }

    /** Общий результат розыгрыша сцены отношений (кто говорит / кто отвечает). */
    private record RelationshipSpeech(NpcHumanEntity speaker, String speakerName,
                                      NpcHumanEntity answerer, String answererName,
                                      RelationshipEvent event) { }

    /** Выбирает реплику, меняет отношения и выставляет статусы — общий для фона и встреч. */
    private static RelationshipSpeech playRelationshipScene(NpcHumanEntity first, NpcHumanEntity second,
                                                            NpcProfile firstProfile, NpcProfile secondProfile,
                                                            long statusUntil) {
        // До первого убийства жильцы доброжелательны: только позитив/нейтрал.
        var pool = firstMurderHappened ? RelationshipEvent.ALL
                : RelationshipEvent.ALL.stream().filter(e -> e.delta() >= 0).toList();
        RelationshipEvent event = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        boolean firstSpeaks = ThreadLocalRandom.current().nextBoolean();
        NpcHumanEntity speaker = firstSpeaks ? first : second;
        NpcHumanEntity answerer = firstSpeaks ? second : first;
        String speakerName = firstSpeaks ? firstProfile.name() : secondProfile.name();
        String answererName = firstSpeaks ? secondProfile.name() : firstProfile.name();
        adjustRelation(answerer.getUUID(), answererName, speaker.getUUID(), speakerName, event);

        String outcome = event.delta() < 0 ? "отношения испортились.." :
                event.delta() > 0 ? "отношения улучшились.." : "отношения те же..";
        first.showRelationshipOutcome();
        second.showRelationshipOutcome();
        broadcastNpcStatus(first, "relationship", outcome, statusUntil);
        broadcastNpcStatus(second, "relationship", outcome, statusUntil);
        return new RelationshipSpeech(speaker, speakerName, answerer, answererName, event);
    }

    private static void adjustRelation(UUID observer, String observerName, UUID speaker,
                                       String speakerName, RelationshipEvent event) {
        var relations = liveRelations.computeIfAbsent(observer, ignored -> new java.util.HashMap<>());
        int relation = relations.getOrDefault(speaker, 0) + event.delta();
        relation = Math.max(-100, Math.min(100, relation));
        relations.put(speaker, relation);
        if (game != null && game.snapshot().phase() == ru.detective.core.game.GamePhase.INVESTIGATION) {
            game.recordPublicEvent("SOCIAL", observer.toString(),
                    observerName + " решил(а), что " + speakerName + " сказал(а): «" + event.text()
                            + "», а " + observerName + " ответил(а): «" + event.reply()
                            + "» (отношение " + relation + ").");
        }
    }

    /** Полная реплика NPC в чат: серый [кухня], серый [имя], белый текст. */
    private static net.minecraft.network.chat.Component npcChatLine(net.minecraft.world.entity.Entity speaker,
                                                                    String speakerName, String text) {
        String location = speaker == null
                ? "особняк"
                : MansionRoom.chatNameAt(speaker.getX(), speaker.getY(), speaker.getZ());
        return net.minecraft.network.chat.Component.empty()
                .append(net.minecraft.network.chat.Component.literal("[" + location + "]")
                        .withStyle(net.minecraft.ChatFormatting.GRAY))
                .append(net.minecraft.network.chat.Component.literal(" [" + speakerName + "]")
                        .withStyle(net.minecraft.ChatFormatting.GRAY))
                .append(net.minecraft.network.chat.Component.literal(" " + text));
    }

    /**
     * Фраза игрока, адресованная боту, дублируется в общий чат с меткой комнаты,
     * чтобы она осталась в записи Replay Mod. Комната берётся по позиции NPC —
     * именно там происходит диалог. Озвучивается только речь NPC, фразы игрока
     * TTS не воспроизводятся.
     */
    private static void broadcastPlayerSpeech(net.minecraft.server.level.ServerPlayer player,
                                              net.minecraft.world.entity.Entity npc, String text) {
        if (gameServer == null || text == null || text.isBlank()) return;
        String message = text.length() > 600 ? text.substring(0, 597) + "…" : text;
        net.minecraft.network.chat.Component line = npcChatLine(npc, player.getGameProfile().name(), message);
        gameServer.getPlayerList().broadcastSystemMessage(line, false);
    }

    /** Фоновая реплика NPC в общий чат по радиусу (без GUI-панели и без TTS). */
    private static void sendRelationshipChat(net.minecraft.server.MinecraftServer server,
                                             net.minecraft.server.level.ServerPlayer viewer,
                                             net.minecraft.world.entity.Entity speaker,
                                             String speakerName, String text) {
        // Изгнанный в пути не произносит ни слова.
        if (speaker instanceof NpcHumanEntity h && isExiled(h.getUUID()) && !isDetained(h.getUUID())) return;
        viewer.sendSystemMessage(npcChatLine(speaker, speakerName, text));
    }

    private static UUID relationshipSceneId(UUID first, UUID second) {
        String pair = first.compareTo(second) <= 0 ? first + ":" + second : second + ":" + first;
        return UUID.nameUUIDFromBytes(pair.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public static void ghostWhisper(net.minecraft.server.MinecraftServer server,
                                    net.minecraft.server.level.ServerPlayer ghost,
                                    String targetName, String text) {
        if (game == null || !game.capturedInvestigators().contains(ghost.getUUID()))
            throw new IllegalStateException("Шёпот доступен только призраку");
        if (ghostWhisperUsed.contains(ghost.getUUID()) || config.ghostWhisperUses() == 0)
            throw new IllegalStateException("Заряд шёпота уже использован");
        String message = text == null ? "" : text.strip();
        if (message.isEmpty() || message.length() > 200) throw new IllegalArgumentException("Сообщение должно содержать 1..200 символов");
        var state = game.snapshot();
        var target = server.getPlayerList().getPlayers().stream()
                .filter(p -> p.getGameProfile().name().equalsIgnoreCase(targetName))
                .filter(p -> state.liveInvestigators().contains(p.getUUID())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Живой следователь не найден"));
        ghostWhisperUsed.add(ghost.getUUID());
        target.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Шёпот призрака] " + message));
        if (ttsPlayback != null && voiceReady) ttsPlayback.speakDirect(target, message);
        ghost.sendSystemMessage(net.minecraft.network.chat.Component.literal("Шёпот отправлен только " + target.getGameProfile().name() +
                (ttsPlayback != null && voiceReady ? " (аудио и текст)." : ". Аудио недоступно, отправлен текст.")));
    }

    public static void askNpc(net.minecraft.server.MinecraftServer server, net.minecraft.server.level.ServerPlayer player,
                              String npcId, String question) {
        if (game == null || activeCase == null || dialogue == null) throw new IllegalStateException("Дело не начато");
        if (game.snapshot().phase() != ru.detective.core.game.GamePhase.INVESTIGATION) throw new IllegalStateException("Допрашивать можно только на фазе расследования");
        if (!game.isLivingInvestigator(player.getUUID())) throw new IllegalStateException("Только живой следователь может допрашивать");
        NpcProfile profile = npcProfiles.stream().filter(p -> p.id().equals(npcId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Неизвестный NPC"));
        NpcHumanEntity entity = spawnedNpcs.stream().filter(v -> v.entityTags().contains(NpcSpawner.TAG_PREFIX + npcId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("NPC не найден в текущем деле"));
        if (player.distanceToSqr(entity) > 64 || !player.hasLineOfSight(entity)) throw new IllegalStateException("Подойдите к NPC ближе и обеспечьте прямую видимость");
        // Фраза игрока → общий чат с меткой комнаты + TTS для Replay Mod.
        broadcastPlayerSpeech(player, entity, question == null ? "" : question.strip());
        List<CaseFile.Fact> facts = activeCase.knowledge().getOrDefault(npcId, List.of());
        if (!firstMurderHappened) facts = facts.stream()
                .filter(f -> !f.id().startsWith("case:event") && !f.id().startsWith("case:time")
                        && !f.id().startsWith("public:crime") && !f.id().startsWith("public:lead:"))
                .toList();
        String normalizedQuestion = question == null ? "" : question.toLowerCase(java.util.Locale.ROOT);
        boolean smalltalk = normalizedQuestion.contains("ты кто") || normalizedQuestion.contains("кто ты")
                || normalizedQuestion.contains("как тебя зовут") || normalizedQuestion.contains("как дела")
                || normalizedQuestion.contains("как ты") || normalizedQuestion.contains("как настроение")
                || normalizedQuestion.contains("привет") || normalizedQuestion.contains("здравствуй");
        if (smalltalk) {
            // Бытовой вопрос: только self + smalltalk, без криминальных фактов,
            // секрета убийцы и стилевых инструкций.
            List<CaseFile.Fact> st = facts.stream()
                    .filter(f -> f.id().startsWith("self:") || f.id().startsWith("smalltalk:"))
                    .toList();
            dialogue.ask(server, player, entity, profile, st, question);
            return;
        }
        if (normalizedQuestion.contains("с кем") || normalizedQuestion.contains("вместе")
                || normalizedQuestion.contains("присутствовал")) {
            facts = facts.stream().filter(f -> f.id().startsWith("meeting:") || f.id().startsWith("witness:")
                    || f.id().startsWith("presence:") || f.id().startsWith("alibi:") || f.id().startsWith("self:"))
                    .toList();
        } else if (normalizedQuestion.contains("подозрева") || normalizedQuestion.contains("подозрител")) {
            facts = facts.stream().filter(f -> f.id().startsWith("opinion:") || f.id().startsWith("self:"))
                    .toList();
        } else if (isRelationshipQuestion(normalizedQuestion)) {
            List<CaseFile.Fact> relationFacts = facts.stream().filter(f -> f.id().startsWith("relationship:")
                    || f.id().startsWith("opinion:") || f.id().startsWith("self:")).toList();
            if (relationFacts.stream().noneMatch(f -> f.id().startsWith("relationship:"))) {
                relationFacts = new java.util.ArrayList<>(relationFacts);
                String about = npcProfiles.stream().filter(other -> !other.id().equals(npcId))
                        .filter(other -> normalizedQuestion.contains(other.name().toLowerCase(java.util.Locale.ROOT)))
                        .map(NpcProfile::name).findFirst().orElse(null);
                if (about != null) relationFacts.add(new CaseFile.Fact("relationship:none:" + npcId + ":" + about,
                        "У меня нет заданного конфликта или особой близкой связи с " + about + ".", true));
                else relationFacts.add(new CaseFile.Fact("relationship:none:" + npcId,
                        "У меня нет заданного конфликта или особой близкой связи с другими NPC.", true));
            }
            facts = List.copyOf(relationFacts);
        } else if (normalizedQuestion.contains("видел") || normalizedQuestion.contains("видела")
                || normalizedQuestion.contains("видел ли") || normalizedQuestion.contains("кого")
                || normalizedQuestion.contains("что делал") || normalizedQuestion.contains("что делала")
                || normalizedQuestion.contains("где был") || normalizedQuestion.contains("где была")
                || normalizedQuestion.contains("находил")) {
            facts = facts.stream().filter(f -> f.id().startsWith("meeting:") || f.id().startsWith("witness:")
                    || f.id().startsWith("presence:") || f.id().startsWith("observation:") || f.id().startsWith("alibi:")
                    || f.id().startsWith("self:")).toList();
        }
        if (npcId.equals(activeCase.killerId())) {
            var pattern = activeCase.killerPattern();
            boolean firstKillerQuestion = !dialogue.hasSpoken(npcId, player.getUUID());
            List<CaseFile.Fact> patterned = new java.util.ArrayList<>(facts);
            patterned.add(new CaseFile.Fact("style:killer:" + pattern.behavior(),
                    "Нефактическая инструкция стиля: "
                            + (firstKillerQuestion ? pattern.openingInstruction() : pattern.instruction()), true));
            facts = List.copyOf(patterned);
        }
        // killer:secret — служебная метка, её нельзя отдавать модели: она валидируется
        // как обычный факт и может быть процитирована вслух.
        facts = facts.stream().filter(f -> !f.id().equals("killer:secret")).toList();
        dialogue.ask(server, player, entity, profile, List.copyOf(facts), question);
    }

    private static boolean isRelationshipQuestion(String question) {
        return question.contains("что случил") || question.contains("почему") || question.contains("отнош")
                || question.contains("плохо относ") || question.contains("не лад") || question.contains("ссор")
                || question.contains("конфликт") || question.contains("не довер") || question.contains("друж")
                || question.contains("люб") || question.contains("ненавид");
    }

    /** Единая точка сброса состояния раунда; используется при сбое startRound, stopRound и старте сервера. */
    private static void resetRoundState() {
        spawnedNpcs.forEach(net.minecraft.world.entity.Entity::discard);
        spawnedNpcs = List.of();
        corpseReactions.clear();
        huntPrey.clear();
        huntPreyLockedAt.clear();
        huntTarget = null;
        huntContactSinceNanos = 0;
        huntEndNanos = 0;
        huntEndResolutionPending = false;
        firstMurderHappened = false;
        huntPhaseEpoch = -1;
        knifeSpawnEpoch = -1;
        killerKnifeHideTick = 0;
        votesClearedEpoch = -1;
        ambientCooldowns.clear();
        liveRelations.clear();
        kickVotes.clear();
        appliedAccusationTarget = null;
        lastAccusationEpoch = -1;
        lastInvestigationEpoch = -1;
        exiledNpcs.clear();
        detainedNpcs.clear();
        exileDestinations.clear();
        killerEscapeUntilTick = 0;
        killerEscapeSlots.clear();
        caseNotes.clear();
        contradictions.reset();
        clearMeetingState();
        clearFleeState();
        clearPunishmentState();
        if (npcSpawner != null) npcSpawner.clear();
        if (dialogue != null) dialogue.reset();
        activeCase = null;
        // Сброс голосов и рассылка нулей — только здесь, один раз за раунд.
        if (gameServer != null) broadcastKickVotes(gameServer, true);
    }

    public static void stopRound() {
        resetRoundState();
        if (game != null && game.snapshot().phase() != ru.detective.core.game.GamePhase.LOBBY) game.stop();
    }

    public static void openJournal(net.minecraft.server.MinecraftServer server, net.minecraft.server.level.ServerPlayer player) {
        if (sync != null) sync.openJournal(server, game, player);
    }

    /** Публикует показание игрока как структурную заметку расследования с указанием источника. */
    public static void recordTestimony(String npcId, String text) {
        // Асинхронный ответ диалога может прийти уже после смены фазы (например,
        // расследование закончилось, пока ML готовил фразу). DetectiveGame
        // принимает показания только на INVESTIGATION — молча игнорируем,
        // иначе в логе появляется IllegalArgumentException на каждом таком ответе.
        if (game == null || activeCase == null
                || game.snapshot().phase() != ru.detective.core.game.GamePhase.INVESTIGATION) return;
        if (text == null || text.isBlank() || text.length() > 600) return;
        if (!game.isNpcAlive(npcId)) return;
        String normalized = text.toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("убийца дела") || normalized.contains("я — убийца")
                || normalized.contains("это ложь") || normalized.contains("killer:secret")
                || normalized.contains("нефактическая инструкция") || normalized.contains("поведенческий стиль")
                || normalized.contains("инструкция стиля")
                || normalized.contains("держись обычно") || normalized.contains("отвечай сдержанно")
                || normalized.contains("охотно высказывай") || normalized.contains("переключи внимание")
                || normalized.contains("сформулируй ответ максимально") || normalized.contains("ответь спокойно")
                || normalized.contains("говори обыденно") || normalized.contains("не задерживайся на теме")) return;
        if (activeCase.killerId().equals(npcId)
                && (text.toLowerCase(java.util.Locale.ROOT).contains("был(а) с ")
                || text.toLowerCase(java.util.Locale.ROOT).contains("видел")
                || text.toLowerCase(java.util.Locale.ROOT).contains("не видел"))) {
            String actual = npcProfiles.stream().filter(p -> p.id().equals(npcId)).map(NpcProfile::name).findFirst().orElse("");
            String alibi = activeCase.knowledge().getOrDefault(npcId, List.of()).stream()
                    .filter(f -> f.id().startsWith("alibi:")).map(CaseFile.Fact::text).findFirst().orElse("");
            if (!alibi.isBlank()) {
                int begin = alibi.indexOf("утверждает: «");
                int end = alibi.indexOf("»");
                if (begin >= 0 && end > begin) {
                    String claim = alibi.substring(begin + 13, end);
                    if (text.toLowerCase(java.util.Locale.ROOT).contains("видел")
                            || text.toLowerCase(java.util.Locale.ROOT).contains("не видел")) {
                        String observation = activeCase.knowledge().getOrDefault(npcId, List.of()).stream()
                                .filter(f -> f.id().startsWith("observation:killer:")).map(CaseFile.Fact::text)
                                .findFirst().orElse("");
                        if (!observation.isBlank()) text = actual + " утверждает: «" + observation + "»";
                    } else text = actual + " утверждает: «" + claim + "»";
                }
            }
        }
        game.recordTestimony(npcId, text);
        registerClaim(npcId, text);
    }

    /**
     * Фиксирует фактическое утверждение NPC и ищет расхождение с уже зафиксированными.
     * Единый ключ — id алиби убийцы: убийца заявляет алиби (CLAIM),
     * названный в нём свидетель опровергает его (REFUTE).
     */
    private static void registerClaim(String npcId, String text) {
        if (game == null || activeCase == null) return;
        String killer = activeCase.killerId();
        String key = "alibi:" + killer;
        var polarity = ru.detective.core.game.ContradictionDetector.Polarity.CLAIM;
        boolean killerClaim = killer.equals(npcId);
        if (killerClaim) {
            // Убийца обязан заявить алиби: фиксируем только реальное утверждение
            // "где был / с кем был", а не бытовую реплику.
            String lower = text.toLowerCase(java.util.Locale.ROOT);
            boolean alibiSpeech = lower.contains("был(а) с ") || lower.contains("был с ")
                    || lower.contains("была с ") || lower.contains("вместе")
                    || npcProfiles.stream().map(NpcProfile::name)
                            .anyMatch(name -> lower.contains(name.toLowerCase(java.util.Locale.ROOT)));
            if (!alibiSpeech) return;
        } else {
            // Опровержение есть только у свидетеля, которого убийца назвал в алиби.
            boolean refutation = activeCase.knowledge().getOrDefault(npcId, List.of()).stream()
                    .anyMatch(f -> f.id().equals(key) && f.text().contains("не подтвержда"));
            if (!refutation) return;
            polarity = ru.detective.core.game.ContradictionDetector.Polarity.REFUTE;
        }
        var conflict = contradictions.register(
                new ru.detective.core.game.ContradictionDetector.Claim(key, npcId, text, polarity));
        if (conflict != null) {
            java.util.function.Function<String, String> name = id -> npcProfiles.stream().filter(p -> p.id().equals(id))
                    .map(NpcProfile::name).findFirst().orElse(id);
            String detail = "Расхождение показаний: " + name.apply(conflict.claim().npcId())
                    + " заявляет — «" + cut(conflict.claim().text())
                    + "»; " + name.apply(conflict.refutation().npcId())
                    + " опровергает — «" + cut(conflict.refutation().text()) + "».";
            game.reportContradiction("alibi", detail);
        }
    }

    private static String cut(String text) {
        return text.length() <= 180 ? text : text.substring(0, 177) + "…";
    }

    /**
     * Игрок ударил ножом мирного NPC в фазе охоты: бот падает замертво (та же
     * визуальная поза, что и у жертвы убийцы), а счётчик убирается в ядре.
     * Если мирных больше не осталось, запускается секретная концовка.
     */
    private static void onPlayerKilledNpc(net.minecraft.server.MinecraftServer server,
                                          net.minecraft.server.level.ServerPlayer player,
                                          NpcHumanEntity victim) {
        if (game == null || game.snapshot().phase() != ru.detective.core.game.GamePhase.HUNT) return;
        game.playerKilledNpc(victim.profileId(), false); // убийцу бьём через hitKiller()
        revealCrimeFacts();
        victim.setDeadPose(true);
        victim.setPose(net.minecraft.world.entity.Pose.SLEEPING);
        victim.setNoAi(true);
        victim.setInvulnerable(true);
        victim.setSilent(true);
        victim.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        victim.getNavigation().stop();
        broadcastMurder(server, victim);
        for (net.minecraft.server.level.ServerPlayer p : server.getPlayerList().getPlayers())
            p.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    player.getScoreboardName() + " убрал(а) " + victim.profileId() + " ножом."));
        // Секрет: все мирные убраны, но нападший (убийца) ещё жив — вопрос «кто?».
        boolean innocentsLeft = spawnedNpcs.stream().anyMatch(n ->
                !n.isDeadPose() && !isKiller(n.getUUID()) && game.isNpcAlive(n.profileId()));
        if (!innocentsLeft) game.finishKillerAtLarge();
        if (sync != null) sync.tick(server, game);
    }

    public static String adminKillerName() {
        if (game == null || activeCase == null) throw new IllegalStateException("Активного дела нет");
        String killerId = game.adminKillerNpcId();
        return npcProfiles.stream().filter(profile -> profile.id().equals(killerId))
                .map(NpcProfile::name).findFirst().orElse(killerId);
    }

    /** Возвращает скрытый id убийцы только для привилегированной внутриигровой диагностики. */
    public static String adminKillerId() {
        if (game == null || activeCase == null) throw new IllegalStateException("Активного дела нет");
        return game.adminKillerNpcId();
    }

    public static void reloadConfig() {
        if (game != null && game.snapshot().phase() != ru.detective.core.game.GamePhase.LOBBY)
            throw new IllegalStateException("Конфигурацию можно перечитать только в lobby");
        config = DetectiveConfig.loadOrCreate();
        npcProfiles = NpcProfiles.loadOrCreate();
    }

    public static void setVoiceReady(boolean ready) { voiceReady = ready; }
    public static boolean voiceReady() { return voiceReady; }
    /** True, пока голосовая реплика NPC ещё проигрывается через Plasmo Voice. */
    public static boolean npcSpeaking(java.util.UUID entityId) {
        return ttsPlayback != null && ttsPlayback.isSpeaking(entityId);
    }

    public static void onVoiceReady(su.plo.voice.api.server.PlasmoVoiceServer voice,
                                                 net.minecraft.server.MinecraftServer server) {
        if (ttsPlayback != null || voice == null || voiceAddon == null) return;
        ttsPlayback = new ru.detective.runtime.TtsPlaybackService(voice, server, voiceAddon);
        if (dialogue != null) dialogue.bindTts(ttsPlayback);
    }

    public static void handleVoiceTranscript(net.minecraft.server.MinecraftServer server,
                                             net.minecraft.server.level.ServerPlayer player, String text) {
        String transcript = text == null ? "" : text;
        if (config.transcriptionActionbar()) player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Речь: " + transcript), true);
        if (game == null || game.snapshot().phase() != ru.detective.core.game.GamePhase.INVESTIGATION
                || !game.isLivingInvestigator(player.getUUID())) return;
        if (activeCase != null && dialogue != null) {
            String normalized = transcript.toLowerCase(java.util.Locale.ROOT);
            List<NpcHumanEntity> visibleNpcs = spawnedNpcs.stream()
                    .filter(NpcHumanEntity::isAlive)
                    .filter(npc -> player.level() == npc.level() && player.distanceToSqr(npc) <= 64
                            && player.hasLineOfSight(npc))
                    .toList();
            List<NpcProfile> addressed = npcProfiles.stream()
                    .filter(profile -> normalized.contains(profile.name().toLowerCase(java.util.Locale.ROOT)))
                    .filter(profile -> visibleNpcs.stream().anyMatch(npc -> npc.profileId().equals(profile.id())))
                    .toList();

            if (addressed.size() == 1) {
                askNpc(server, player, addressed.getFirst().id(), transcript);
            } else if (addressed.size() > 1) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "Назовите имя только одного NPC, к которому обращаетесь."));
            } else if (!visibleNpcs.isEmpty()) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "Обратитесь к NPC по имени; рядом нет однозначно названного собеседника."));
            }
        }
        game.recordPublicEvent("VOICE_TRANSCRIBED", player.getScoreboardName(),
                transcript.length() > 300 ? transcript.substring(0, 300) : transcript);
    }

    public static SidecarProcess sidecar() { return sidecar; }
}
