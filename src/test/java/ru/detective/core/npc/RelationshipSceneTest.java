package ru.detective.core.npc;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RelationshipSceneTest {
    @Test
    void selectsTwoTurnAmbientExchangeFromNegativeReciprocalRelationship() {
        var first = new NpcProfile("npc_1", "Анна", "", "serena", Map.of("npc_2", -80));
        var second = new NpcProfile("npc_2", "Борис", "", "ryan", Map.of("npc_1", -60));

        var scene = RelationshipScene.between(first, second);

        assertNotNull(scene);
        assertEquals(-70, scene.score());
        assertEquals("сильный конфликт", scene.label());
        assertEquals(2, scene.ambientLines().size());
        assertTrue(scene.allowedFacts().stream().anyMatch(line -> line.contains("не подтверждает алиби")));
    }

    @Test
    void oneSidedConfiguredRelationshipStillCreatesScene() {
        var first = new NpcProfile("npc_1", "Анна", "", "serena", Map.of("npc_2", -80));
        var second = new NpcProfile("npc_2", "Борис", "", "ryan", Map.of());

        var scene = RelationshipScene.between(first, second);
        assertNotNull(scene);
        assertEquals(-80, scene.score());
    }
}
