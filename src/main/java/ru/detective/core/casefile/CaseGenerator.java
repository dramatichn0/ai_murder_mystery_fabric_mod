package ru.detective.core.casefile;

import ru.detective.core.npc.NpcProfile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Создаёт серверную истину плюс детерминированные частичные знания и показания по каждому NPC. */
public final class CaseGenerator {
    private static final String[] ROOMS = {"кухне", "главном зале", "библиотеке",
            "столовой", "коридоре у спален", "кабинете хозяина"};

    public CaseFile create(List<NpcProfile> roster, List<String> npcIds, String killerProfileId) {
        if (roster.size() != npcIds.size() || roster.size() < 3 || !npcIds.contains(killerProfileId))
            throw new IllegalArgumentException("Для связного дела нужны минимум три NPC и согласованный состав");
        Map<String, NpcProfile> profiles = new LinkedHashMap<>();
        for (int i = 0; i < roster.size(); i++) {
            if (!roster.get(i).id().equals(npcIds.get(i))) throw new IllegalArgumentException("Состав NPC не совпадает с профилями");
            profiles.put(npcIds.get(i), roster.get(i));
        }

        String caseId = java.util.UUID.randomUUID().toString();
        String killerName = profiles.get(killerProfileId).name();
        List<CaseFile.Fact> allKnowledge = new ArrayList<>();
        List<CaseFile.Fact> publicTestimonies = new ArrayList<>();
        Set<String> truthIds = new LinkedHashSet<>();

        add(allKnowledge, truthIds, "case:event", "В особняке произошло преступление.");
        add(allKnowledge, truthIds, "case:time", "Преступление произошло во время последнего ночного обхода.");

        // Выбираем двух невиновных свидетелей. Ложное алиби убийцы называет одного из них,
        // при этом свидетели действительно встречались и могут описать это независимо.
        List<String> witnesses = npcIds.stream().filter(id -> !id.equals(killerProfileId)).limit(2).toList();
        String witnessId = witnesses.get(0);
        String witnessName = profiles.get(witnessId).name();
        String meetingRoom = ROOMS[Math.floorMod((caseId + ":meeting").hashCode(), ROOMS.length)];
        String meetingPhrase = switch (meetingRoom) {
            case "кухне" -> "на кухне";
            case "столовой" -> "в столовой";
            case "библиотеке" -> "в библиотеке";
            case "главном зале" -> "в главном зале";
            case "кабинете хозяина" -> "в кабинете хозяина";
            default -> "в " + meetingRoom;
        };
        String secondWitnessId = witnesses.get(1);
        String secondWitnessName = profiles.get(secondWitnessId).name();
        add(allKnowledge, truthIds, "meeting:" + witnessId,
                witnessName + " и " + secondWitnessName
                        + " действительно встретились " + meetingPhrase + " во время второго обхода.");

        String partnerId = secondWitnessId;
        String partnerName = profiles.get(partnerId).name();
        String killerRoom = ROOMS[(java.util.Arrays.asList(ROOMS).indexOf(meetingRoom) + 1) % ROOMS.length];
        String killerObservation = "Во время второго обхода " + killerName + " находился(лась) "
                + roomPhrase(killerRoom) + " и не видел(а) встречи " + meetingPhrase + ".";
        add(allKnowledge, truthIds, "presence:" + killerProfileId, killerObservation);
        add(allKnowledge, truthIds, "observation:killer:" + witnessId,
                killerName + " не видел(а) встречу " + witnessName + " и " + secondWitnessName
                        + " " + meetingPhrase + " во время второго обхода.");
        String falseAlibi = killerName + " утверждает: «Во время второго обхода я был(а) с "
                + witnessName + " " + meetingPhrase + "» (это ложь).";
        allKnowledge.add(new CaseFile.Fact("alibi:" + killerProfileId, falseAlibi, false));
        truthIds.add("crime:" + killerProfileId);

        Map<String, List<CaseFile.Fact>> knowledge = new LinkedHashMap<>();
        for (String npcId : npcIds) {
            NpcProfile profile = profiles.get(npcId);
            List<CaseFile.Fact> known = new ArrayList<>();
            known.add(new CaseFile.Fact("self:" + npcId, "Я — " + profile.name() + ".", true));
            // Бытовые факты: дают модели человеческий ответ на "ты кто" / "как дела",
            // не подменяя его детективным "я не подозреваю себя".
            known.add(new CaseFile.Fact("smalltalk:identity:" + npcId,
                    "Я — " + profile.name() + ", " + profile.role() + ".", true));
            known.add(new CaseFile.Fact("smalltalk:mood:" + npcId,
                    "Да всё нормально, спасибо. Дела свои делаю, всё в порядке. А у вас как?", true));
            known.add(allKnowledge.get(0));
            known.add(allKnowledge.get(1));

            if (npcId.equals(killerProfileId)) {
                // Убийца сразу придумывает себе факты: ложное алиби плюс два
                // сфабрикованных «наблюдения» против невиновных. Они проходят
                // через те же фильтры допроса, что и настоящие улики.
                known.add(new CaseFile.Fact("alibi:" + killerProfileId,
                        falseAlibi.replace(" (это ложь)", ""), false));
                known.add(new CaseFile.Fact("killer:secret", "Я — убийца; скрывай роль и не признавайся.", true));
                known.add(new CaseFile.Fact("meeting:cover", witnessName + " и " + partnerName
                        + " действительно встретились " + meetingPhrase + " во время второго обхода. Это правда, которой можно прикрыть ложное алиби.", true));
                known.add(new CaseFile.Fact("witness:fabricated:" + killerProfileId + ":1",
                        "Я видел(а), как " + witnessName + " выходил(а) из " + killerRoom
                                + " во время второго обхода. Проверьте это.", false));
                known.add(new CaseFile.Fact("observation:fabricated:" + killerProfileId + ":2",
                        "Мне показалось, что " + partnerName + " скрывался(лась) в коридоре у спален, когда все искали убийцу.", false));
                known.add(allKnowledge.get(3));
                known.add(allKnowledge.get(4));
            } else if (npcId.equals(witnessId) || npcId.equals(partnerId)) {
                known.add(allKnowledge.get(2));
                known.add(new CaseFile.Fact("witness:" + npcId,
                        "Я лично присутствовал(а) при встрече " + witnessName + " и " + partnerName
                                + " " + meetingPhrase + " во время второго обхода.", true));
                if (npcId.equals(witnessId)) {
                    known.add(new CaseFile.Fact("alibi:" + killerProfileId,
                            killerName + " сказал(а), что был(а) со мной " + meetingPhrase
                                    + " во время второго обхода, но я этого не подтверждаю.", false));
                }
                known.add(new CaseFile.Fact("opinion:innocent", "Я не подозреваю себя: я помню, чем занимался(лась) во время второго обхода.", true));
            } else {
                // Присутствующий не всеведущ: он знает только своё местоположение
                // и может выражать подозрение как личное мнение, но не как доказательство.
                known.add(new CaseFile.Fact("presence:" + npcId,
                        "Во время второго обхода я находился(лась) в " + ROOMS[(npcIds.indexOf(npcId) + 2) % ROOMS.length] + ".", true));
                known.add(new CaseFile.Fact("opinion:innocent", "Я не подозреваю себя: я помню, чем занимался(лась) во время второго обхода.", true));
            }

            // Почти все недолюбливают убийцу: его имя — естественная зацепка,
            // а не случайный «самый доверяемый» сосед, как было раньше.
            String suspicionTarget = killerProfileId.equals(npcId) ? null : killerProfileId;
            for (Map.Entry<String, Integer> relationship : profile.relationships().entrySet()) {
                NpcProfile other = profiles.get(relationship.getKey());
                int reciprocal = other == null ? 0 : other.relationships().getOrDefault(npcId, 0);
                if (other != null && (relationship.getValue() <= -20 || reciprocal <= -20)) {
                    int relationScore = (relationship.getValue() + reciprocal) / 2;
                    String description = relationScore < 0 ? "отношения напряжённые" : "отношения неоднозначные";
                    known.add(new CaseFile.Fact("relationship:" + npcId + ":" + other.id(),
                            "Между мной и " + other.name() + " " + description + " (взаимная оценка "
                                    + relationScore + " из -100..100). Причина должна быть уточнена у меня; это социальный факт, не улика и не доказательство причастности.", true));
                }
            }
            if (suspicionTarget != null) {
                String targetName = profiles.get(suspicionTarget).name();
                String opinion = "Мне не нравится, как " + targetName
                        + " держится после обхода; но это только моё мнение, а не алиби.";
                known.add(new CaseFile.Fact("opinion:" + npcId + ":" + suspicionTarget, opinion, true));
            } else {
                String targetId = npcIds.stream().filter(id -> !id.equals(npcId)).findFirst().orElseThrow();
                known.add(new CaseFile.Fact("opinion:" + npcId + ":" + targetId,
                        "У меня нет оснований подозревать " + profiles.get(targetId).name() + ". Это мнение, а не подтверждённое алиби.", true));
                known.add(new CaseFile.Fact("opinion:" + npcId + ":" + killerProfileId,
                        "Мне не нравится, как " + killerName + " держится после обхода; но это только моё мнение, а не алиби.", true));
            }
            knowledge.put(npcId, List.copyOf(known));
        }

        // Начальная зацепка в журнале; фактический рассказ и противоречие выявляются
        // на допросах и записываются как показания с указанием источника.
        publicTestimonies.add(new CaseFile.Fact("public:crime", "В особняке произошло преступление во время последнего ночного обхода.", true));
        publicTestimonies.add(new CaseFile.Fact("public:lead:" + killerProfileId,
                "Начните с " + witnessName + " и " + secondWitnessName + ": выясните, где и когда они встретились. Затем спросите остальных, кто мог подтвердить эту встречу.", false));

        KillerPattern pattern = KillerPattern.forCase(caseId, killerProfileId);
        // Ролевой профиль остаётся на сервере; в приватный контекст диалога убийцы уходит
        // только поведенческая инструкция, а публичная ложь — проверяемое утверждение.
        return new CaseFile(caseId, killerProfileId, knowledge, truthIds, publicTestimonies, pattern);
    }

    private void add(List<CaseFile.Fact> facts, Set<String> truthIds, String id, String text) {
        facts.add(new CaseFile.Fact(id, text, true));
        truthIds.add(id);
    }

    private static String roomPhrase(String room) {
        return switch (room) {
            case "кухне" -> "на кухне";
            case "столовой" -> "в столовой";
            case "библиотеке" -> "в библиотеке";
            case "главном зале" -> "в главном зале";
            case "кабинете хозяина" -> "в кабинете хозяина";
            default -> "в " + room;
        };
    }
}
