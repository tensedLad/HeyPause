package com.bnt.heypause;

/**
 * Every detection number in one place. They are guesses until Phase 4 testing.
 * Plain Java. Treat an object as read-only once it is in use: change a copy.
 */
final class ModeConfig {

    enum Mode { QUIET, NORMAL, GYM }

    // Audio format. Fixed by the speech model.
    static final int SAMPLE_RATE = 16_000;
    static final int FRAME_SAMPLES = 512;
    static final int FRAME_MS = 32;

    // Recommended by the android-vad library.
    static final int VAD_SPEECH_MS = 50;
    static final int VAD_SILENCE_MS = 300;

    final Mode mode;

    /** Uses the strictest speech setting, for noisy places. */
    final boolean strictVad;

    /** How much louder than the background speech must be. */
    int marginDb;

    /** Length of the window that decides a trigger. */
    int holdMs;

    /** Share of the hold window that must be near speech. */
    int holdPercent;

    /** Used instead of marginDb in DUCKED, when it is lower. */
    int duckedMarginDb = 4;

    /** An earphone mic with a background above this probably hears the song. */
    int micLeakDb = -50;

    /** The phone mic is kept when its background is at least this much quieter. */
    int micBetterDb = 6;

    /** How long each mic is measured, and the wait before trying again. */
    int micTryMs = 3_000;
    int micRetryMs = 60_000;

    /** DUCKED becomes PAUSED after this much near speech... */
    int pauseSpeechMs = 1_500;

    /** ...within this much time. */
    int pauseWindowMs = 4_000;

    /** Quiet time before DUCKED returns to LISTENING. */
    int duckedQuietMs = 3_000;

    /**
     * Quiet time before PAUSED returns to LISTENING. Raised from 5 s after a real
     * conversation: 8 of 12 returns were cut off again within 5 s, and none at 10 s.
     */
    int pausedQuietMs = 10_000;

    /** After the user presses play, triggers are ignored for this long. */
    int ignoreAfterPlayMs = 10_000;

    /** Music must be off this long before the mic closes. Covers gaps between songs. */
    int musicStopMs = 5_000;

    /** While PAUSED, music heard for this long means the user pressed play. */
    int userPlayMs = 500;

    /** DUCKED volume, as a share of the normal volume steps. Half sounds like a third. */
    int quieterPercent = 50;

    /** Time to get quieter, and again to fade out before a pause. */
    int fadeDownMs = 1_000;

    /** Time to rise from almost silent to the normal volume. */
    int fadeUpMs = 3_000;

    /** How far back the background level looks. */
    int backgroundSeconds = 15;

    /** Which percentile of recent levels counts as background. */
    int backgroundPercentile = 20;

    /** Levels needed before the background can be trusted. */
    int warmUpMs = 1_000;

    private ModeConfig(Mode mode, boolean strictVad, int marginDb, int holdMs, int holdPercent) {
        this.mode = mode;
        this.strictVad = strictVad;
        this.marginDb = marginDb;
        this.holdMs = holdMs;
        this.holdPercent = holdPercent;
    }

    static ModeConfig forMode(Mode mode) {
        switch (mode) {
            case QUIET:
                return new ModeConfig(mode, false, 12, 300, 70);
            case GYM:
                return new ModeConfig(mode, true, 5, 800, 70);
            case NORMAL:
            default:
                // 70% missed short words over music: 3 triggers instead of 8 in a real log.
                return new ModeConfig(mode, false, 8, 500, 50);
        }
    }

    ModeConfig copy() {
        ModeConfig copy = new ModeConfig(mode, strictVad, marginDb, holdMs, holdPercent);
        copy.duckedMarginDb = duckedMarginDb;
        copy.micLeakDb = micLeakDb;
        copy.micBetterDb = micBetterDb;
        copy.micTryMs = micTryMs;
        copy.micRetryMs = micRetryMs;
        copy.pauseSpeechMs = pauseSpeechMs;
        copy.pauseWindowMs = pauseWindowMs;
        copy.duckedQuietMs = duckedQuietMs;
        copy.pausedQuietMs = pausedQuietMs;
        copy.ignoreAfterPlayMs = ignoreAfterPlayMs;
        copy.musicStopMs = musicStopMs;
        copy.userPlayMs = userPlayMs;
        copy.quieterPercent = quieterPercent;
        copy.fadeDownMs = fadeDownMs;
        copy.fadeUpMs = fadeUpMs;
        copy.backgroundSeconds = backgroundSeconds;
        copy.backgroundPercentile = backgroundPercentile;
        copy.warmUpMs = warmUpMs;
        return copy;
    }

    /** Number of whole frames that cover the given time, at least one. */
    static int frames(int ms) {
        return Math.max(1, (ms + FRAME_MS - 1) / FRAME_MS);
    }

    /** One line for the test log. No commas, so it fits in one CSV column. */
    String describe() {
        return "margin_db=" + marginDb
                + " hold_ms=" + holdMs
                + " hold_percent=" + holdPercent
                + " ducked_margin_db=" + duckedMarginDb
                + " mic_leak_db=" + micLeakDb
                + " mic_better_db=" + micBetterDb
                + " mic_try_ms=" + micTryMs
                + " mic_retry_ms=" + micRetryMs
                + " pause_speech_ms=" + pauseSpeechMs
                + " pause_window_ms=" + pauseWindowMs
                + " ducked_quiet_ms=" + duckedQuietMs
                + " paused_quiet_ms=" + pausedQuietMs
                + " ignore_after_play_ms=" + ignoreAfterPlayMs
                + " music_stop_ms=" + musicStopMs
                + " user_play_ms=" + userPlayMs
                + " quieter_percent=" + quieterPercent
                + " fade_down_ms=" + fadeDownMs
                + " fade_up_ms=" + fadeUpMs
                + " background_s=" + backgroundSeconds
                + " background_percentile=" + backgroundPercentile
                + " warm_up_ms=" + warmUpMs
                + " strict_vad=" + strictVad;
    }
}
