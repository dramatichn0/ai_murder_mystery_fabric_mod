package ru.detective.network;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;

/** Регистрирует кодеки общих игровых пакетов ровно один раз при инициализации мода. */
public final class DetectiveNetworking {
    private DetectiveNetworking() {}

    public static void registerCommon() {
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.SUBTITLE_TYPE, DetectivePayloads.Subtitle.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.NPC_STATE_TYPE, DetectivePayloads.NpcState.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.PHASE_TYPE, DetectivePayloads.Phase.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.JOURNAL_TYPE, DetectivePayloads.Journal.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.ROSTER_TYPE, DetectivePayloads.Roster.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.OPEN_JOURNAL_TYPE, DetectivePayloads.OpenJournal.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.ALERT_TYPE, DetectivePayloads.Alert.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
                DetectivePayloads.ASK_NPC_TYPE, DetectivePayloads.AskNpc.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
                DetectivePayloads.KICK_VOTE_TYPE, DetectivePayloads.KickVote.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
                DetectivePayloads.JOURNAL_REQUEST_TYPE, DetectivePayloads.JournalRequest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.KICK_VOTES_TYPE, DetectivePayloads.KickVotes.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
                DetectivePayloads.SECRET_ENDING_TYPE, DetectivePayloads.SecretEnding.CODEC);
    }
}
