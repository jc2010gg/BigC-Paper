package dev.linqfy.bigCasares.modules.acidrain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Washing the acid off removes what the acid gave and nothing else. */
class AcidRainEffectMarksTest {
    private static final UUID ANA = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final AcidRainEffectMarks<String> marks = new AcidRainEffectMarks<>();

    /** An effect as the player carries it. */
    private record Effect(int amplifier, int duration) { }

    private List<Effect> left(String type, long now, Effect... carried) {
        return marks.foreign(ANA, type, List.of(carried), Effect::amplifier, Effect::duration, now);
    }

    @Test
    void onlyTheEffectTheAcidGaveIsItsOwn() {
        marks.applied(ANA, "poison", 0, 60, 1_000);
        assertEquals(List.of(), left("poison", 1_000, new Effect(0, 60)));
        assertEquals(List.of(), left("poison", 1_040, new Effect(0, 19)), "running out, a tick either way");
        assertEquals(1, left("slowness", 1_040, new Effect(0, 20)).size(), "never given by the acid");
        assertFalse(marks.ours(UUID.randomUUID(), "poison", 0, 60, 1_000), "another player's");
        assertFalse(marks.ours(ANA, "poison", 0, -1, 1_000), "without end: a command's");
    }

    /** Slowness I for 40 ticks from a puddle; with 10 left, a pool gives Slowness I for 30. That one is the pool's. */
    @Test
    void anEffectOfTheSameStrengthThatTookItsPlaceIsNotTheAcids() {
        marks.applied(ANA, "slowness", 0, 40, 1_000);
        marks.given(ANA, "slowness", 0, 30, 1_030);
        assertEquals(1, left("slowness", 1_030, new Effect(0, 30)).size());
        assertTrue(marks.types(ANA).isEmpty());
        // One that ends a single tick later, given while the acid's was hidden under a stronger one.
        marks.applied(ANA, "slowness", 0, 40, 2_000);
        marks.given(ANA, "slowness", 0, 31, 2_010);
        assertEquals(2, left("slowness", 2_010, new Effect(1, 10), new Effect(0, 31)).size());
        // One without end.
        marks.applied(ANA, "slowness", 0, 40, 3_000);
        marks.given(ANA, "slowness", 0, -1, 3_010);
        assertTrue(marks.types(ANA).isEmpty());
        // A shorter one changes nothing in the game, so the effect is still the acid's.
        marks.applied(ANA, "slowness", 0, 40, 4_000);
        marks.given(ANA, "slowness", 0, 10, 4_010);
        assertEquals(List.of(), left("slowness", 4_010, new Effect(0, 30)));
    }

    /** Poison I for 60 ticks from a flask with a monster's Poison II for 40 over it: only the hidden one is washed off. */
    @Test
    void theAcidUnderAStrongerEffectIsWashedOffAndTheStrongerOneStays() {
        marks.applied(ANA, "poison", 0, 60, 1_000);
        marks.given(ANA, "poison", 1, 40, 1_005); // stronger: it covers the acid's, it does not replace it
        assertEquals(List.of(new Effect(1, 30)), left("poison", 1_010, new Effect(1, 30), new Effect(0, 50)));
        // And the other way round: the acid's on top, a longer weaker one from elsewhere waiting under it.
        marks.applied(ANA, "poison", 1, 20, 2_000);
        assertEquals(List.of(new Effect(0, 600)), left("poison", 2_000, new Effect(1, 20), new Effect(0, 600)));
    }

    @Test
    void anEffectThatWentAwayLeavesNoMarkForTheNextOne() {
        marks.applied(ANA, "poison", 0, 60, 1_000);
        marks.removed(ANA, "poison"); // milk, death or its own end
        assertEquals(1, left("poison", 1_020, new Effect(0, 40)).size());
        marks.applied(ANA, "poison", 0, 60, 1_000);
        marks.forget(ANA);
        assertTrue(marks.types(ANA).isEmpty());
    }
}
