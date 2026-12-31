package com.bnt.heypause;

/**
 * Decides between the earphone mic and the phone mic. Plain Java, no Android code.
 *
 * <p>Many wired earphones leak the song into their own mic, which hides a normal
 * voice. So when the earphone mic hears a loud background, the phone mic gets a
 * short try, and the mic with the clearly quieter background is kept.
 */
final class MicChooser {

    enum Mic { EARPHONE, PHONE }

    /** What the user wants. AUTO lets this class decide. */
    enum Choice { AUTO, EARPHONE, PHONE }

    private Choice choice = Choice.AUTO;
    private boolean hasEarphoneMic;
    private boolean phoneMicWorks = true;

    private Mic mic = Mic.PHONE;
    private boolean trying;
    private float earphoneBackground;
    private int frames;
    private int retryFrames;

    /** Call when the mic opens for new music, or when earphones change. */
    void reset(boolean hasEarphoneMic, Choice choice) {
        if (hasEarphoneMic != this.hasEarphoneMic) {
            phoneMicWorks = true;
        }
        this.hasEarphoneMic = hasEarphoneMic;
        this.choice = choice;
        mic = hasEarphoneMic && choice != Choice.PHONE ? Mic.EARPHONE : Mic.PHONE;
        trying = false;
        frames = 0;
        retryFrames = 0;
    }

    Mic mic() {
        return mic;
    }

    /** Some phones cannot use their own mic while earphones with a mic are connected. */
    void phoneMicFailed() {
        if (hasEarphoneMic) {
            phoneMicWorks = false;
            mic = Mic.EARPHONE;
            trying = false;
            frames = 0;
        }
    }

    /**
     * Call for every frame while LISTENING to playing music.
     *
     * @return true when the mic must change now
     */
    boolean onFrame(float backgroundDb, ModeConfig config) {
        if (choice != Choice.AUTO || !hasEarphoneMic || !phoneMicWorks) {
            return false;
        }
        if (mic == Mic.PHONE && !trying) {
            return false;
        }
        if (retryFrames > 0) {
            retryFrames--;
            return false;
        }
        if (++frames < ModeConfig.frames(config.micTryMs)) {
            return false;
        }
        frames = 0;
        if (!trying) {
            if (backgroundDb < config.micLeakDb) {
                return false;
            }
            earphoneBackground = backgroundDb;
            trying = true;
            mic = Mic.PHONE;
            return true;
        }
        trying = false;
        if (backgroundDb <= earphoneBackground - config.micBetterDb) {
            return false;
        }
        mic = Mic.EARPHONE;
        retryFrames = ModeConfig.frames(config.micRetryMs);
        return true;
    }
}
