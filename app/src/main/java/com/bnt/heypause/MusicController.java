package com.bnt.heypause;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.SystemClock;
import android.view.KeyEvent;

/**
 * Makes other apps' music quieter, pauses it and brings it back.
 *
 * <p>Uses only audio focus and never changes the volume. If HeyPause crashes,
 * Android gives the focus back, so the music cannot stay low.
 *
 * <p>Not thread-safe: the caller must lock.
 */
final class MusicController {

    private final AudioManager audioManager;
    private final AudioFocusRequest quieter;
    private final AudioFocusRequest pause;

    /** What HeyPause holds now: quieter, pause or null. */
    private AudioFocusRequest held;
    private boolean refused;

    /** @param onTakenOver runs on the handler when another app starts playing for good */
    MusicController(Context context, Handler handler, Runnable onTakenOver) {
        audioManager = context.getSystemService(AudioManager.class);
        quieter = request(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, handler, onTakenOver);
        pause = request(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, handler, onTakenOver);
    }

    /** Makes the music match the state. */
    void apply(DecisionEngine.State state) {
        switch (state) {
            case DUCKED:
                hold(quieter);
                break;
            case PAUSED:
                hold(pause);
                break;
            default:
                release();
                break;
        }
    }

    boolean isHolding() {
        return held != null;
    }

    /** True when Android said no to the last request. */
    boolean wasRefused() {
        return refused;
    }

    /** Like the play button on earphones. Only for when the user asks for it. */
    void pressPlay() {
        long now = SystemClock.uptimeMillis();
        audioManager.dispatchMediaKeyEvent(new KeyEvent(now, now,
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0));
        audioManager.dispatchMediaKeyEvent(new KeyEvent(now, now,
                KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0));
    }

    private void hold(AudioFocusRequest wanted) {
        if (held == wanted) {
            return;
        }
        refused = audioManager.requestAudioFocus(wanted)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (refused) {
            return;
        }
        // Release the old request only now. Otherwise the music would jump to
        // full volume for a moment between quieter and paused.
        AudioFocusRequest old = held;
        held = wanted;
        if (old != null) {
            audioManager.abandonAudioFocusRequest(old);
        }
    }

    private void release() {
        refused = false;
        if (held != null) {
            audioManager.abandonAudioFocusRequest(held);
            held = null;
        }
    }

    private static AudioFocusRequest request(int gain, Handler handler, Runnable onTakenOver) {
        return new AudioFocusRequest.Builder(gain)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setOnAudioFocusChangeListener(new FocusListener(onTakenOver), handler)
                .build();
    }

    /** A class, not a lambda: Android tells the two requests apart by their listener. */
    private static final class FocusListener implements AudioManager.OnAudioFocusChangeListener {
        private final Runnable onTakenOver;

        FocusListener(Runnable onTakenOver) {
            this.onTakenOver = onTakenOver;
        }

        @Override
        public void onAudioFocusChange(int change) {
            // A permanent loss means the user pressed play somewhere. Short losses,
            // such as a notification sound, end by themselves.
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                onTakenOver.run();
            }
        }
    }
}
