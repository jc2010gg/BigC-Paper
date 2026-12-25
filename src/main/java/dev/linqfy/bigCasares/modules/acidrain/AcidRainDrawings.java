package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.tideframe.PixelImage;
import dev.linqfy.bigCasares.modules.tideframe.ScreenOverlays;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * The storm's drawings, each made once. What a player sees depends only on the level, the frame and whether the rain has
 * just burned them, never on who they are, so everyone in the rain shares the same few drawings instead of the server
 * painting a 256 x 144 canvas per player twice a second.
 */
final class AcidRainDrawings {
    private final Function<PixelImage, ScreenOverlays.Drawing> prepare;
    private final Map<Integer, ScreenOverlays.Drawing> exposed = new HashMap<>();
    /** The sign changes every second and is the same for everyone: only the current one is worth keeping. */
    private Sign sign;
    private ScreenOverlays.Drawing signDrawing;

    private record Sign(int seconds, int total, int frame) { }

    AcidRainDrawings() {
        this(ScreenOverlays::prepare);
    }

    AcidRainDrawings(Function<PixelImage, ScreenOverlays.Drawing> prepare) {
        this.prepare = prepare;
    }

    ScreenOverlays.Drawing exposed(AcidRainLevel level, int frame, boolean burned) {
        int looped = Math.floorMod(frame, AcidRainScreens.FRAMES);
        int key = (level.ordinal() * AcidRainScreens.FRAMES + looped) * 2 + (burned ? 1 : 0);
        return exposed.computeIfAbsent(key, missing -> prepare.apply(AcidRainScreens.exposed(level, looped, burned)));
    }

    ScreenOverlays.Drawing warning(int seconds, int total, int frame) {
        Sign wanted = new Sign(seconds, total, frame);
        if (!wanted.equals(sign)) {
            signDrawing = prepare.apply(AcidRainScreens.warning(seconds, total, frame));
            sign = wanted;
        }
        return signDrawing;
    }

    void clear() {
        exposed.clear();
        sign = null;
        signDrawing = null;
    }
}
