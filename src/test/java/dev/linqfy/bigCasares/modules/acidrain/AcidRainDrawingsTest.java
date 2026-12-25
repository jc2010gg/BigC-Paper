package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.tideframe.ScreenOverlays;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The review case: the canvas was painted for every player twice a second, though they all see the same one. */
class AcidRainDrawingsTest {
    private final AtomicInteger painted = new AtomicInteger();
    private final AcidRainDrawings drawings = new AcidRainDrawings(art -> {
        painted.incrementAndGet();
        return ScreenOverlays.prepare(art);
    });

    @Test
    void anHourOfRainForAHundredPlayersPaintsEachFrameOnce() {
        for (int second = 0; second < 3_600; second++) {
            var first = drawings.exposed(AcidRainLevel.TOXIC, second, false);
            for (int player = 1; player < 100; player++) assertSame(first, drawings.exposed(AcidRainLevel.TOXIC, second, false));
        }
        assertEquals(AcidRainScreens.FRAMES, painted.get());
    }

    @Test
    void theLoopClosesWithoutAJumpAndEachStateHasItsOwnDrawing() {
        for (AcidRainLevel level : AcidRainLevel.values()) {
            for (int frame = 0; frame < AcidRainScreens.FRAMES; frame++) {
                assertSame(drawings.exposed(level, frame, false), drawings.exposed(level, frame + AcidRainScreens.FRAMES, false));
                var now = AcidRainScreens.exposed(level, frame, false);
                var later = AcidRainScreens.exposed(level, frame + AcidRainScreens.FRAMES, false);
                for (int y = 0; y < 144; y++) for (int x = 0; x < 256; x++) assertEquals(now.get(x, y), later.get(x, y));
            }
            assertNotSame(drawings.exposed(level, 0, false), drawings.exposed(level, 0, true));
            assertNotSame(drawings.exposed(level, 0, false), drawings.exposed(level, 1, false));
        }
    }

    @Test
    void theSignIsPaintedOncePerSecondForEveryone() {
        for (int player = 0; player < 50; player++) drawings.warning(25, 30, 4);
        assertEquals(1, painted.get());
        assertNotSame(drawings.warning(25, 30, 4), drawings.warning(24, 30, 5));
        assertTrue(painted.get() <= 3);
    }
}
