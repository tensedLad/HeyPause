package com.bnt.heypause;

import java.util.Arrays;

/** Measures loudness and tracks the background level. Plain Java, no Android code. */
final class NoiseTracker {

    /** Reported for digital silence, where the real value would be minus infinity. */
    static final float SILENCE_DB = -96f;

    private final float[] levels;
    private final float[] sorted;
    private final int percentile;
    private final int warmUpFrames;

    private int next;
    private int count;
    private float background = SILENCE_DB;

    NoiseTracker(ModeConfig config) {
        int size = ModeConfig.frames(config.backgroundSeconds * 1_000);
        levels = new float[size];
        sorted = new float[size];
        percentile = config.backgroundPercentile;
        warmUpFrames = Math.min(size, ModeConfig.frames(config.warmUpMs));
    }

    /** A copy that can be fed without changing this one. */
    NoiseTracker(NoiseTracker other) {
        levels = other.levels.clone();
        sorted = other.sorted.clone();
        percentile = other.percentile;
        warmUpFrames = other.warmUpFrames;
        next = other.next;
        count = other.count;
        background = other.background;
    }

    /** Loudness of one frame in dBFS. 0 is the loudest possible. */
    static float levelDb(short[] frame) {
        double sum = 0;
        for (short sample : frame) {
            sum += (double) sample * sample;
        }
        double rms = Math.sqrt(sum / frame.length);
        if (rms == 0) {
            return SILENCE_DB;
        }
        return (float) (20 * Math.log10(rms / 32768));
    }

    void add(float levelDb) {
        // Exact silence means the mic gave no data, for example while it starts.
        // It is not a quiet room, so it must not pull the background down.
        if (levelDb <= SILENCE_DB) {
            return;
        }
        levels[next] = levelDb;
        next = (next + 1) % levels.length;
        count = Math.min(count + 1, levels.length);

        System.arraycopy(levels, 0, sorted, 0, count);
        Arrays.sort(sorted, 0, count);
        background = sorted[(count - 1) * percentile / 100];
    }

    float backgroundDb() {
        return background;
    }

    /** False until there are enough levels to trust the background. */
    boolean isReady() {
        return count >= warmUpFrames;
    }
}
