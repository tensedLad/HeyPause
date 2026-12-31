package com.bnt.heypause;

/**
 * The app's states and timers. Plain Java, no Android code.
 *
 * <p>Time is counted in audio frames, not clock time, so a late batch of frames
 * cannot shorten or stretch a timer. Not thread-safe: the caller must lock.
 */
final class DecisionEngine {

    enum State { OFF, WAITING, LISTENING, DUCKED, PAUSED, SUSPENDED }

    private ModeConfig config;
    private State state = State.OFF;
    private boolean musicPlaying;
    private boolean suspended;

    /** Recent near-speech answers, newest at next - 1. */
    private boolean[] history;
    private int next;
    private int filled;

    private int quietFrames;
    private int ignoreFrames;
    private int musicOffFrames;

    /** While PAUSED: the music really stopped, so hearing it again is the user. */
    private boolean pauseWorked;
    private int userPlayFrames;

    private boolean nearSpeech;
    private int triggerCount;
    private int pauseCount;

    DecisionEngine(ModeConfig config) {
        setConfig(config);
    }

    void setConfig(ModeConfig config) {
        this.config = config;
        history = new boolean[ModeConfig.frames(Math.max(config.holdMs, config.pauseWindowMs))];
        clearHistory();
    }

    void start() {
        suspended = false;
        triggerCount = 0;
        pauseCount = 0;
        enterIdle();
    }

    void stop() {
        state = State.OFF;
        nearSpeech = false;
    }

    /**
     * Tells the engine whether music is playing now. Music starting ends WAITING at
     * once. Everything else waits for {@link #onFrame}, so short gaps do no harm.
     */
    void setMusicPlaying(boolean playing) {
        musicPlaying = playing;
        if (playing && state == State.WAITING) {
            enterIdle();
        }
    }

    boolean isMusicPlaying() {
        return musicPlaying;
    }

    /** True during a call, or while another app has the mic. */
    void setSuspended(boolean suspended) {
        if (suspended == this.suspended) {
            return;
        }
        this.suspended = suspended;
        if (suspended && state != State.OFF && state != State.WAITING) {
            state = State.SUSPENDED;
            musicOffFrames = 0;
        } else if (!suspended && state == State.SUSPENDED) {
            enterListening();
        }
    }

    /** The music can no longer be heard privately, so nothing may bring it back. */
    void onEarphonesLost() {
        musicPlaying = false;
        if (state != State.OFF) {
            state = State.WAITING;
        }
    }

    /** The user wants the music back, so triggers are ignored for a while. */
    void onUserPlay() {
        if (state == State.DUCKED || state == State.PAUSED || state == State.LISTENING) {
            enterListening();
            ignoreFrames = ModeConfig.frames(config.ignoreAfterPlayMs);
        }
    }

    /** Handles one audio frame and returns the state after it. */
    State onFrame(boolean vadSpeech, float levelDb, float backgroundDb, boolean backgroundReady) {
        nearSpeech = false;
        if (state == State.OFF || state == State.WAITING) {
            return state;
        }
        if (state == State.PAUSED) {
            if (userPressedPlay()) {
                onUserPlay();
                return state;
            }
        } else if (musicIsOver()) {
            state = State.WAITING;
            return state;
        }
        if (state == State.SUSPENDED) {
            return state;
        }

        nearSpeech = backgroundReady && vadSpeech && levelDb >= backgroundDb + marginDb();

        if (ignoreFrames > 0) {
            ignoreFrames--;
            return state;
        }

        history[next] = nearSpeech;
        next = (next + 1) % history.length;
        filled = Math.min(filled + 1, history.length);
        quietFrames = nearSpeech ? 0 : quietFrames + 1;

        switch (state) {
            case LISTENING:
                if (holdReached()) {
                    state = State.DUCKED;
                    triggerCount++;
                }
                break;
            case DUCKED:
                if (nearInLast(ModeConfig.frames(config.pauseWindowMs))
                        >= ModeConfig.frames(config.pauseSpeechMs)) {
                    state = State.PAUSED;
                    pauseCount++;
                    pauseWorked = false;
                    userPlayFrames = 0;
                } else if (quietFrames >= ModeConfig.frames(config.duckedQuietMs)) {
                    enterListening();
                }
                break;
            case PAUSED:
                if (quietFrames >= ModeConfig.frames(config.pausedQuietMs)) {
                    enterListening();
                }
                break;
            default:
                break;
        }
        return state;
    }

    /** The song is already quieter in DUCKED, but the background still remembers it louder. */
    private int marginDb() {
        return state == State.DUCKED ? Math.min(config.marginDb, config.duckedMarginDb)
                : config.marginDb;
    }

    State state() {
        return state;
    }

    /** Whether the last frame was speech and loud enough. */
    boolean isNearSpeech() {
        return nearSpeech;
    }

    int triggerCount() {
        return triggerCount;
    }

    int pauseCount() {
        return pauseCount;
    }

    /** Counts this frame. True when the music has been off for long enough. */
    private boolean musicIsOver() {
        musicOffFrames = musicPlaying ? 0 : musicOffFrames + 1;
        return musicOffFrames >= ModeConfig.frames(config.musicStopMs);
    }

    /** Counts this frame. True when music plays again after our pause stopped it. */
    private boolean userPressedPlay() {
        if (!musicPlaying) {
            pauseWorked = true;
            userPlayFrames = 0;
        } else if (pauseWorked) {
            userPlayFrames++;
        }
        return userPlayFrames >= ModeConfig.frames(config.userPlayMs);
    }

    private boolean holdReached() {
        int hold = ModeConfig.frames(config.holdMs);
        int needed = (hold * config.holdPercent + 99) / 100;
        return filled >= hold && nearInLast(hold) >= needed;
    }

    private int nearInLast(int frames) {
        int near = 0;
        for (int i = 1; i <= Math.min(frames, filled); i++) {
            if (history[(next - i + history.length) % history.length]) {
                near++;
            }
        }
        return near;
    }

    private void enterIdle() {
        if (!musicPlaying) {
            state = State.WAITING;
        } else if (suspended) {
            state = State.SUSPENDED;
            musicOffFrames = 0;
        } else {
            enterListening();
        }
    }

    private void enterListening() {
        state = State.LISTENING;
        ignoreFrames = 0;
        // A music app needs a moment to start again after a pause.
        musicOffFrames = 0;
        clearHistory();
    }

    private void clearHistory() {
        next = 0;
        filled = 0;
        quietFrames = 0;
    }
}
