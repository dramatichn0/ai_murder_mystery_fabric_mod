package ru.detective.core.casefile;

import org.junit.jupiter.api.Test;
import ru.detective.core.npc.NpcProfile;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CaseGeneratorTest {
    private static final List<NpcProfile> ROSTER = List.of(
            new NpcProfile("npc_1", "Анна", "Архивистка", "serena", Map.of("npc_2", -60)),
            new NpcProfile("npc_2", "Борис", "Механик", "ryan", Map.of("npc_1", -60)),
            new NpcProfile("npc_3", "Вера", "Врач", "vivian", Map.of()),
            new NpcProfile("npc_4", "Григорий", "Сторож", "uncle_fu", Map.of()));

    @Test
    void generatesVerifiableFalseAlibiAndIndependentWitnessesWithoutExposingTruth() {
        var ids = ROSTER.stream().map(NpcProfile::id).toList();
        CaseFile file = new CaseGenerator().create(ROSTER, ids, "npc_4");

        assertEquals(4, file.knowledge().size());
        var killerFacts = file.knowledge().get("npc_4");
        assertTrue(killerFacts.stream().anyMatch(f -> f.id().equals("alibi:npc_4") && !f.verified()));
        assertTrue(killerFacts.stream().noneMatch(f -> f.text().contains("Убийца дела —")));
        assertTrue(file.knowledge().get("npc_1").stream().anyMatch(f -> f.id().startsWith("witness:")
                && f.text().contains("второго обхода")));
        assertTrue(file.knowledge().get("npc_2").stream().anyMatch(f -> f.id().startsWith("witness:")
                && f.text().contains("второго обхода")));
        assertTrue(file.knowledge().get("npc_1").stream().anyMatch(f -> f.id().startsWith("alibi:npc_4")
                && !f.verified()));
        assertTrue(file.knowledge().get("npc_3").stream().anyMatch(f -> f.id().startsWith("opinion:")));
        assertTrue(file.investigationFacts().stream().anyMatch(f -> f.id().equals("public:crime")));
        assertTrue(file.investigationFacts().stream().anyMatch(f -> f.id().startsWith("public:lead:")
                && f.text().contains("Анна") && f.text().contains("Борис")
                && f.text().contains("где и когда")));
        assertTrue(file.investigationFacts().stream().noneMatch(f -> f.text().contains("Убийца дела —")));
        assertTrue(file.truthFactIds().stream().filter(id -> id.startsWith("presence:")).count() >= 1);
        assertTrue(file.knowledge().get("npc_4").stream().anyMatch(f -> f.id().startsWith("observation:killer:")));
        assertTrue(file.knowledge().get("npc_1").stream().anyMatch(f -> f.id().startsWith("meeting:")));
        assertTrue(file.knowledge().values().stream().flatMap(List::stream)
                .filter(f -> f.id().startsWith("presence:")).noneMatch(f -> f.text().contains("сад")));
        assertTrue(killerFacts.stream().anyMatch(f -> f.id().equals("presence:npc_4")));
    }

    @Test
    void rejectsLessThanThreeNpcsBecauseNoIndependentAlibiCheckIsPossible() {
        var roster = ROSTER.subList(0, 2);
        assertThrows(IllegalArgumentException.class, () -> new CaseGenerator().create(
                roster, roster.stream().map(NpcProfile::id).toList(), "npc_2"));
    }

    @Test
    void relationshipKnowledgeIsAvailableForDirectQuestionsButIsNotEvidenceOfGuilt() {
        var ids = ROSTER.stream().map(NpcProfile::id).toList();
        CaseFile file = new CaseGenerator().create(ROSTER, ids, "npc_4");
        var relationship = file.knowledge().get("npc_1").stream()
                .filter(f -> f.id().startsWith("relationship:") && f.text().contains("Борис"))
                .findFirst().orElseThrow();

        assertTrue(relationship.verified());
        assertTrue(relationship.text().contains("Борис"));
        assertTrue(relationship.text().contains("не улика"));
    }

    @Test
    void unreciprocatedRelationshipStillCreatesSceneForSocialRoulette() {
        var anna = new NpcProfile("npc_1", "Анна", "Архивистка", "serena", Map.of("npc_2", -80));
        var boris = new NpcProfile("npc_2", "Борис", "Механик", "ryan", Map.of());
        var scene = ru.detective.core.npc.RelationshipScene.between(anna, boris);
        assertNotNull(scene);
        assertEquals(-80, scene.score());
    }

    @Test
    void killerPatternIsDeterministicAndKeepsLieWithinSupportedFalsifiableSet() {
        var first = ru.detective.core.casefile.KillerPattern.forCase("case-seed", "npc_3");
        var second = ru.detective.core.casefile.KillerPattern.forCase("case-seed", "npc_3");
        assertEquals(first, second);
        assertEquals(ru.detective.core.casefile.KillerPattern.Lie.BORROWED_ALIBI, first.lie());
        assertFalse(first.instruction().toLowerCase(java.util.Locale.ROOT).contains("улика"));
    }
}
