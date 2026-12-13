package ru.detective.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.UUID;

/** Серверно-авторитетные wire-записи, общие для common и client исходников. */
public final class DetectivePayloads {
    public static final CustomPacketPayload.Type<Subtitle> SUBTITLE_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "subtitle"));
    public static final CustomPacketPayload.Type<NpcState> NPC_STATE_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "npc_state"));
    public static final CustomPacketPayload.Type<Phase> PHASE_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "phase"));
    public static final CustomPacketPayload.Type<OpenJournal> OPEN_JOURNAL_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "open_journal"));
    public static final CustomPacketPayload.Type<Journal> JOURNAL_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "journal"));
    public static final CustomPacketPayload.Type<Roster> ROSTER_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "roster"));
    public static final CustomPacketPayload.Type<Alert> ALERT_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "alert"));
    public static final CustomPacketPayload.Type<AskNpc> ASK_NPC_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "ask_npc"));
    public static final CustomPacketPayload.Type<KickVote> KICK_VOTE_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "kick_vote"));
    public static final CustomPacketPayload.Type<KickVotes> KICK_VOTES_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "kick_votes"));
    public static final CustomPacketPayload.Type<JournalRequest> JOURNAL_REQUEST_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "journal_request"));
    public static final CustomPacketPayload.Type<SecretEnding> SECRET_ENDING_TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("detective", "secret_ending"));

    /** Секретная концовка: экран с текстом и счётчиками. */
    public record SecretEnding(String outcome, int kills, int mistakes) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, SecretEnding> CODEC = StreamCodec.of(
                (buf, value) -> { buf.writeUtf(value.outcome, 32); buf.writeVarInt(value.kills); buf.writeVarInt(value.mistakes); },
                buf -> new SecretEnding(buf.readUtf(32), buf.readVarInt(), buf.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return SECRET_ENDING_TYPE; }
    }

    private static final StreamCodec<RegistryFriendlyByteBuf, UUID> UUID_CODEC =
            new StreamCodec<>() {
                @Override public UUID decode(RegistryFriendlyByteBuf buf) { return buf.readUUID(); }
                @Override public void encode(RegistryFriendlyByteBuf buf, UUID value) { buf.writeUUID(value); }
            };

    public record Subtitle(UUID npcId, String displayName, String sentence, String emotion,
                           int page, int pageCount, long startTick, long endTick)
            implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, Subtitle> CODEC =
                StreamCodec.of(Subtitle::encode, Subtitle::decode);
        private static void encode(RegistryFriendlyByteBuf buf, Subtitle value) {
            UUID_CODEC.encode(buf, value.npcId);
            buf.writeUtf(value.displayName, 64);
            buf.writeUtf(value.sentence, 600);
            buf.writeUtf(value.emotion, 32);
            buf.writeVarInt(value.page);
            buf.writeVarInt(value.pageCount);
            buf.writeLong(value.startTick);
            buf.writeLong(value.endTick);
        }
        private static Subtitle decode(RegistryFriendlyByteBuf buf) {
            return new Subtitle(UUID_CODEC.decode(buf), buf.readUtf(64), buf.readUtf(600), buf.readUtf(32),
                    buf.readVarInt(), buf.readVarInt(), buf.readLong(), buf.readLong());
        }
        @Override public Type<? extends CustomPacketPayload> type() { return SUBTITLE_TYPE; }
    }

    public record NpcState(UUID npcId, String displayName, String state, String text, long endTick)
            implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, NpcState> CODEC =
                StreamCodec.of(NpcState::encode, NpcState::decode);
        private static void encode(RegistryFriendlyByteBuf buf, NpcState value) {
            UUID_CODEC.encode(buf, value.npcId);
            buf.writeUtf(value.displayName, 64);
            buf.writeUtf(value.state, 16);
            buf.writeUtf(value.text, 600);
            buf.writeLong(value.endTick);
        }
        private static NpcState decode(RegistryFriendlyByteBuf buf) {
            return new NpcState(UUID_CODEC.decode(buf), buf.readUtf(64), buf.readUtf(16), buf.readUtf(600), buf.readLong());
        }
        @Override public Type<? extends CustomPacketPayload> type() { return NPC_STATE_TYPE; }
    }

    public record Phase(String phase, long round, long epoch, int secondsRemaining, int totalSeconds)
            implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, Phase> CODEC =
                StreamCodec.of(Phase::encode, Phase::decode);
        private static void encode(RegistryFriendlyByteBuf buf, Phase value) {
            buf.writeUtf(value.phase, 32);
            buf.writeVarLong(value.round);
            buf.writeVarLong(value.epoch);
            buf.writeVarInt(value.secondsRemaining);
            buf.writeVarInt(value.totalSeconds);
        }
        private static Phase decode(RegistryFriendlyByteBuf buf) {
            return new Phase(buf.readUtf(32), buf.readVarLong(), buf.readVarLong(), buf.readVarInt(), buf.readVarInt());
        }
        @Override public Type<? extends CustomPacketPayload> type() { return PHASE_TYPE; }
    }

    public record OpenJournal() implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, OpenJournal> CODEC = StreamCodec.of(
                (buf, value) -> {}, buf -> new OpenJournal());
        @Override public Type<? extends CustomPacketPayload> type() { return OPEN_JOURNAL_TYPE; }
    }

    public record Roster(long epoch, java.util.List<String> ids, java.util.List<String> names,
                         java.util.List<String> roles, java.util.List<Boolean> dead) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, Roster> CODEC = StreamCodec.of(Roster::encode, Roster::decode);
        public Roster { ids = java.util.List.copyOf(ids); names = java.util.List.copyOf(names); dead = java.util.List.copyOf(dead); }
        private static void encode(RegistryFriendlyByteBuf buf, Roster value) {
            buf.writeVarLong(value.epoch); buf.writeVarInt(value.ids.size());
            for (int i = 0; i < value.ids.size(); i++) {
                buf.writeUtf(value.ids.get(i), 64); buf.writeUtf(value.names.get(i), 64);
                buf.writeUtf(value.roles.get(i), 100); buf.writeBoolean(value.dead.get(i));
            }
        }
        private static Roster decode(RegistryFriendlyByteBuf buf) {
            long epoch = buf.readVarLong(); int size = buf.readVarInt();
            if (size < 0 || size > 64) throw new IllegalArgumentException("Некорректный размер ростера");
            java.util.List<String> ids = new java.util.ArrayList<>(), names = new java.util.ArrayList<>(), roles = new java.util.ArrayList<>();
            java.util.List<Boolean> dead = new java.util.ArrayList<>();
            for (int i = 0; i < size; i++) { ids.add(buf.readUtf(64)); names.add(buf.readUtf(64)); roles.add(buf.readUtf(100)); dead.add(buf.readBoolean()); }
            return new Roster(epoch, ids, names, roles, dead);
        }
        @Override public Type<? extends CustomPacketPayload> type() { return ROSTER_TYPE; }
    }

    public record Journal(long sequence, long epoch, long round, String phase,
                          String eventType, String subject, String detail, boolean publicEntry,
                          String sourceKind)
            implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, Journal> CODEC =
                StreamCodec.of(Journal::encode, Journal::decode);
        private static void encode(RegistryFriendlyByteBuf buf, Journal value) {
            buf.writeVarLong(value.sequence);
            buf.writeVarLong(value.epoch);
            buf.writeVarLong(value.round);
            buf.writeUtf(value.phase, 32);
            buf.writeUtf(value.eventType, 64);
            buf.writeUtf(value.subject, 128);
            buf.writeUtf(value.detail, 600);
            buf.writeBoolean(value.publicEntry);
            buf.writeUtf(value.sourceKind, 16);
        }
        private static Journal decode(RegistryFriendlyByteBuf buf) {
            return new Journal(buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readUtf(32),
                    buf.readUtf(64), buf.readUtf(128), buf.readUtf(600), buf.readBoolean(), buf.readUtf(16));
        }
        @Override public Type<? extends CustomPacketPayload> type() { return JOURNAL_TYPE; }
    }

    public record Alert(String kind, String title, String subtitle) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, Alert> CODEC = StreamCodec.of(
                (buf, value) -> { buf.writeUtf(value.kind, 32); buf.writeUtf(value.title, 64); buf.writeUtf(value.subtitle, 240); },
                buf -> new Alert(buf.readUtf(32), buf.readUtf(64), buf.readUtf(240)));
        @Override public Type<? extends CustomPacketPayload> type() { return ALERT_TYPE; }
    }

    /** Запрос клиента с экрана взаимодействия с NPC в мире. */
    public record AskNpc(String npcId, String question) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, AskNpc> CODEC = StreamCodec.of(
                (buf, value) -> { buf.writeUtf(value.npcId, 64); buf.writeUtf(value.question, 2000); },
                buf -> new AskNpc(buf.readUtf(64), buf.readUtf(2000)));
        @Override public Type<? extends CustomPacketPayload> type() { return ASK_NPC_TYPE; }
    }

    /** Запрос клиента добавить или убрать общий голос этого следователя против одного NPC. */
    public record KickVote(String npcId) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, KickVote> CODEC = StreamCodec.of(
                (buf, value) -> buf.writeUtf(value.npcId, 32), buf -> new KickVote(buf.readUtf(32)));
        @Override public Type<? extends CustomPacketPayload> type() { return KICK_VOTE_TYPE; }
    }

    public record JournalRequest() implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, JournalRequest> CODEC = StreamCodec.of(
                (buf, value) -> {}, buf -> new JournalRequest());
        @Override public Type<? extends CustomPacketPayload> type() { return JOURNAL_REQUEST_TYPE; }
    }

    /** Серверно-авторитетные счётчики голосов по текущему составу дела. */
    public record KickVotes(long epoch, java.util.List<String> ids, java.util.List<Integer> counts)
            implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, KickVotes> CODEC = StreamCodec.of(
                KickVotes::encode, KickVotes::decode);
        public KickVotes {
            ids = java.util.List.copyOf(ids); counts = java.util.List.copyOf(counts);
            if (ids.size() != counts.size() || ids.size() > 64
                    || counts.stream().anyMatch(count -> count < 0 || count > 2))
                throw new IllegalArgumentException("Некорректное состояние голосов за исключение");
        }
        private static void encode(RegistryFriendlyByteBuf buf, KickVotes value) {
            buf.writeVarLong(value.epoch); buf.writeVarInt(value.ids.size());
            for (int i = 0; i < value.ids.size(); i++) { buf.writeUtf(value.ids.get(i), 32); buf.writeVarInt(value.counts.get(i)); }
        }
        private static KickVotes decode(RegistryFriendlyByteBuf buf) {
            long epoch = buf.readVarLong(); int size = buf.readVarInt();
            if (size < 0 || size > 64) throw new IllegalArgumentException("Некорректный размер ростера голосов");
            java.util.List<String> ids = new java.util.ArrayList<>();
            java.util.List<Integer> counts = new java.util.ArrayList<>();
            for (int i = 0; i < size; i++) {
                ids.add(buf.readUtf(32)); int count = buf.readVarInt();
                if (count < 0 || count > 2) throw new IllegalArgumentException("Некорректное число голосов");
                counts.add(count);
            }
            return new KickVotes(epoch, ids, counts);
        }
        @Override public Type<? extends CustomPacketPayload> type() { return KICK_VOTES_TYPE; }
    }

    private DetectivePayloads() {}
}
