package com.bnt.heypause;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class NoiseTrackerTest {

    private final NoiseTracker tracker =
            new NoiseTracker(ModeConfig.forMode(ModeConfig.Mode.NORMAL));

    @Test
    public void levelIsMeasuredInDbfs() {
        assertEquals(0f, NoiseTracker.levelDb(frameOf(Short.MIN_VALUE)), 0.01f);
        assertEquals(-20f, NoiseTracker.levelDb(frameOf((short) 3277)), 0.01f);
        assertEquals(NoiseTracker.SILENCE_DB, NoiseTracker.levelDb(frameOf((short) 0)), 0f);
    }

    @Test
    public void needsAboutOneSecondBeforeItIsReady() {
        add(-50, 31);
        assertFalse(tracker.isReady());
        add(-50, 1);
        assertTrue(tracker.isReady());
    }

    @Test
    public void speechWithGapsDoesNotRaiseTheBackground() {
        for (int i = 0; i < 20; i++) {
            add(-25, 15);
            add(-55, 8);
        }
        assertEquals(-55f, tracker.backgroundDb(), 0.01f);
    }

    @Test
    public void followsTheRoomWhenItGetsLouderAndQuieter() {
        int window = ModeConfig.frames(15_000);
        add(-60, window);
        add(-35, window);
        assertEquals(-35f, tracker.backgroundDb(), 0.01f);
        add(-60, window);
        assertEquals(-60f, tracker.backgroundDb(), 0.01f);
    }

    @Test
    public void digitalSilenceIsIgnored() {
        add(-50, 40);
        add(NoiseTracker.SILENCE_DB, 400);
        assertEquals(-50f, tracker.backgroundDb(), 0.01f);
    }

    @Test
    public void aCopyDoesNotChangeTheOriginal() {
        add(-45, 100);
        NoiseTracker copy = new NoiseTracker(tracker);
        assertTrue(copy.isReady());
        for (int i = 0; i < 500; i++) {
            copy.add(-57);
        }
        assertEquals(-57f, copy.backgroundDb(), 0.01f);
        assertEquals(-45f, tracker.backgroundDb(), 0.01f);
    }

    private void add(float level, int times) {
        for (int i = 0; i < times; i++) {
            tracker.add(level);
        }
    }

    private static short[] frameOf(short value) {
        short[] frame = new short[ModeConfig.FRAME_SAMPLES];
        Arrays.fill(frame, value);
        return frame;
    }
}
