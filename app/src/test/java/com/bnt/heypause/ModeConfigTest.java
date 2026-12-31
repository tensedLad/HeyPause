package com.bnt.heypause;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class ModeConfigTest {

    @Test
    public void holdTimesMatchTheFrameCountsInTheSpec() {
        assertEquals(10, holdFrames(ModeConfig.Mode.QUIET));
        assertEquals(16, holdFrames(ModeConfig.Mode.NORMAL));
        assertEquals(25, holdFrames(ModeConfig.Mode.GYM));
    }

    @Test
    public void copyKeepsEveryNumberAndIsIndependent() {
        ModeConfig original = ModeConfig.forMode(ModeConfig.Mode.GYM);
        original.marginDb = 1;
        original.holdMs = 2;
        original.holdPercent = 3;
        original.pauseSpeechMs = 4;
        original.pauseWindowMs = 5;
        original.duckedQuietMs = 6;
        original.pausedQuietMs = 7;
        original.ignoreAfterPlayMs = 8;
        original.backgroundSeconds = 9;
        original.backgroundPercentile = 10;
        original.warmUpMs = 11;
        original.musicStopMs = 12;
        original.userPlayMs = 13;
        original.quieterPercent = 14;
        original.fadeDownMs = 15;
        original.fadeUpMs = 16;
        original.duckedMarginDb = 21;
        original.micLeakDb = 17;
        original.micBetterDb = 18;
        original.micTryMs = 19;
        original.micRetryMs = 20;

        ModeConfig copy = original.copy();
        assertEquals(original.describe(), copy.describe());
        assertEquals(original.mode, copy.mode);

        copy.marginDb = 20;
        assertEquals(1, original.marginDb);
    }

    @Test
    public void descriptionFitsInOneCsvColumn() {
        assertFalse(ModeConfig.forMode(ModeConfig.Mode.NORMAL).describe().contains(","));
    }

    private static int holdFrames(ModeConfig.Mode mode) {
        return ModeConfig.frames(ModeConfig.forMode(mode).holdMs);
    }
}
