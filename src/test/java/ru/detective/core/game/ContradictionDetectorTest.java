package ru.detective.core.game;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ContradictionDetectorTest {
    @Test
    void killerClaimAndWitnessRefutationProduceOneConflict() {
        var detector = new ContradictionDetector();
        var claim = new ContradictionDetector.Claim("alibi:npc_4", "npc_4",
                "Я был с Анной на кухне.", ContradictionDetector.Polarity.CLAIM);
        var refutation = new ContradictionDetector.Claim("alibi:npc_4", "npc_1",
                "Он говорит, что был со мной, но я этого не подтверждаю.",
                ContradictionDetector.Polarity.REFUTE);

        assertNull(detector.register(claim));
        ContradictionDetector.Conflict conflict = detector.register(refutation);
        assertNotNull(conflict);
        assertEquals("npc_4", conflict.claim().npcId());
        assertEquals("npc_1", conflict.refutation().npcId());
        // Повтор того же опровержения улику не дублирует.
        assertNull(detector.register(refutation));
    }

    @Test
    void sameNpcCannotContradictHimselfAndUnrelatedKeysAreIgnored() {
        var detector = new ContradictionDetector();
        detector.register(new ContradictionDetector.Claim("alibi:npc_4", "npc_4", "Был с Анной.",
                ContradictionDetector.Polarity.CLAIM));
        assertNull(detector.register(new ContradictionDetector.Claim("alibi:npc_4", "npc_4", "Был с Анной.",
                ContradictionDetector.Polarity.REFUTE)));
        assertNull(detector.register(new ContradictionDetector.Claim("presence:npc_2", "npc_2", "Был в зале.",
                ContradictionDetector.Polarity.CLAIM)));
    }

    @Test
    void resetForgetsEverything() {
        var detector = new ContradictionDetector();
        detector.register(new ContradictionDetector.Claim("alibi:npc_4", "npc_4", "Был с Анной.",
                ContradictionDetector.Polarity.CLAIM));
        detector.reset();
        assertNull(detector.register(new ContradictionDetector.Claim("alibi:npc_4", "npc_1", "Не подтверждаю.",
                ContradictionDetector.Polarity.REFUTE)));
    }
}
