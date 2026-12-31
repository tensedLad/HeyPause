package com.bnt.heypause;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.util.List;

/**
 * Makes the music quieter, pauses it and brings it back, always gradually.
 *
 * <p>Android's own "quieter" is sudden and cannot be adjusted, so this moves the
 * media volume. To keep that safe:
 * <ul>
 * <li>The normal volume is saved before the first change.</li>
 * <li>It is put back as soon as the music has paused, not only when it returns.</li>
 * <li>It is put back after a crash, or the next time HeyPause opens.</li>
 * <li>When the user changes the volume, that choice is kept.</li>
 * </ul>
 *
 * <p>One object for the whole app. Use it only on the main thread.
 */
final class MusicController {

    /** Not 0, because some music apps stop playing when the volume is off. */
    private static final int FLOOR = 1;

    private static final long STEP_MS = 40;
    private static final long CHECK_MS = 100;

    /** Lets the last bit of sound finish before the volume goes back up. */
    private static final long STOPPED_FOR_MS = 400;

    /** How long a music app gets to start again. */
    private static final long START_TIMEOUT_MS = 5_000;

    /** Android moves the sound to new earphones a moment after they connect. */
    private static final long ROUTE_DELAY_MS = 1_000;

    private static final long RECOVER_FADE_MS = 3_000;

    private static final AudioAttributes MEDIA = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build();

    /** Used to guess the output on older Android versions. Most likely first. */
    private static final int[] OUTPUTS = {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    };

    private static MusicController instance;

    private final AudioManager audioManager;
    private final SettingsStore store;
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Only for the steps of a change, so that they can all be cancelled at once. */
    private final Handler steps = new Handler(Looper.getMainLooper());
    private final AudioFocusRequest pause;

    private Runnable onTakenOver;
    private boolean holding;
    private volatile boolean refused;

    // The change in progress. normal is NONE when the volume is untouched.
    private int output;
    private int normal = SettingsStore.NONE;
    private int lastSet;

    static MusicController get(Context context) {
        if (instance == null) {
            instance = new MusicController(context.getApplicationContext());
        }
        return instance;
    }

    private MusicController(Context context) {
        audioManager = context.getSystemService(AudioManager.class);
        store = new SettingsStore(context);
        pause = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setOnAudioFocusChangeListener(this::onFocusChange, handler)
                .build();

        // Covers earphones that were unplugged while their volume was lowered.
        audioManager.registerAudioDeviceCallback(new AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(AudioDeviceInfo[] devices) {
                handler.postDelayed(MusicController.this::recover, ROUTE_DELAY_MS);
            }
        }, handler);

        Thread.UncaughtExceptionHandler next = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            restoreNow();
            if (next != null) {
                next.uncaughtException(thread, error);
            }
        });
    }

    /** Runs when another app starts playing for good, so the user pressed play. */
    void setOnTakenOver(Runnable onTakenOver) {
        this.onTakenOver = onTakenOver;
    }

    /** Makes the music match the state. */
    void apply(DecisionEngine.State state, ModeConfig config) {
        steps.removeCallbacksAndMessages(null);
        switch (state) {
            case DUCKED:
                makeQuieter(config);
                break;
            case PAUSED:
                fadeTo(FLOOR, config.fadeDownMs, this::pauseMusic);
                break;
            case SUSPENDED:
                // A call can move the sound to another output, so do not wait for a fade.
                restoreNow();
                release();
                break;
            default:
                bringBack(config);
                break;
        }
    }

    /** Puts back a volume that was left lowered, for example when Android killed the app. */
    void recover() {
        if (normal != SettingsStore.NONE || !adoptLeftover()) {
            return;
        }
        if (audioManager.isMusicActive()) {
            fadeTo(normal, RECOVER_FADE_MS, this::restoreNow);
        } else {
            restoreNow();
        }
    }

    /** True when Android said no to the last pause. Safe on any thread. */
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

    // ---- Steps ----

    private void makeQuieter(ModeConfig config) {
        if (startChange()) {
            int target = Math.max(FLOOR, Math.round(normal * config.quieterPercent / 100f));
            fadeTo(target, config.fadeDownMs, () -> { });
        }
    }

    private void pauseMusic() {
        if (!holding) {
            holding = audioManager.requestAudioFocus(pause)
                    == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            refused = !holding;
        }
        restoreWhenStopped(0);
    }

    /** The volume goes back to normal while nothing plays, so it is rarely left low. */
    private void restoreWhenStopped(long quietMs) {
        if (quietMs >= STOPPED_FOR_MS) {
            restoreNow();
            return;
        }
        long next = audioManager.isMusicActive() ? 0 : quietMs + CHECK_MS;
        steps.postDelayed(() -> restoreWhenStopped(next), CHECK_MS);
    }

    private void bringBack(ModeConfig config) {
        if (!holding) {
            release();
            fadeUp(config);
            return;
        }
        // If music already plays, the user started it. A dip would only annoy.
        boolean startsQuiet = !audioManager.isMusicActive() && startChange();
        if (startsQuiet) {
            setLowered(FLOOR);
        }
        release();
        if (startsQuiet) {
            fadeUpWhenPlaying(config, 0);
        } else {
            fadeUp(config);
        }
    }

    /** Tells the music app that it can continue. */
    private void release() {
        refused = false;
        if (holding) {
            holding = false;
            audioManager.abandonAudioFocusRequest(pause);
        }
    }

    private void fadeUpWhenPlaying(ModeConfig config, long waitedMs) {
        if (audioManager.isMusicActive()) {
            fadeUp(config);
        } else if (waitedMs >= START_TIMEOUT_MS) {
            restoreNow();
        } else {
            steps.postDelayed(() -> fadeUpWhenPlaying(config, waitedMs + CHECK_MS), CHECK_MS);
        }
    }

    private void fadeUp(ModeConfig config) {
        // Checked first, so the volume never rises above one the user just chose.
        if (!stillOurs()) {
            return;
        }
        // From half way, the rise takes half the time.
        long duration = (long) config.fadeUpMs * (normal - lastSet) / Math.max(1, normal - FLOOR);
        fadeTo(normal, duration, this::restoreNow);
    }

    // ---- Volume ----

    /** Moves the volume evenly, then runs the next step. */
    private void fadeTo(int target, long durationMs, Runnable next) {
        if (!startChange()) {
            next.run();
            return;
        }
        fadeStep(lastSet, target, SystemClock.uptimeMillis(), durationMs, next);
    }

    private void fadeStep(int from, int target, long startedAt, long durationMs, Runnable next) {
        if (!stillOurs()) {
            next.run();
            return;
        }
        long elapsed = SystemClock.uptimeMillis() - startedAt;
        if (elapsed >= durationMs) {
            setLowered(target);
            next.run();
            return;
        }
        setLowered(from + Math.round((float) (target - from) * elapsed / durationMs));
        steps.postDelayed(() -> fadeStep(from, target, startedAt, durationMs, next), STEP_MS);
    }

    /** Remembers the normal volume. False when there is nothing to lower. */
    private boolean startChange() {
        if (normal != SettingsStore.NONE && stillOurs()) {
            return true;
        }
        if (adoptLeftover()) {
            return true;
        }
        int now = volume();
        if (audioManager.isVolumeFixed() || now <= FLOOR) {
            return false;
        }
        output = currentOutput();
        normal = now;
        lastSet = now;
        return true;
    }

    /** Takes over a change that was never finished. False when there is none. */
    private boolean adoptLeftover() {
        int now = currentOutput();
        int saved = store.normalVolume(now);
        if (saved == SettingsStore.NONE) {
            return false;
        }
        // A different volume means the user has changed it since. Keep theirs.
        if (Math.abs(volume() - store.loweredVolume(now)) > tolerance(now)) {
            store.clearVolume(now);
            return false;
        }
        output = now;
        normal = saved;
        lastSet = volume();
        return true;
    }

    /** False when the user changed the volume or the sound moved to another output. */
    private boolean stillOurs() {
        if (normal == SettingsStore.NONE) {
            return false;
        }
        if (currentOutput() != output) {
            // Keep the saved volume for when that output is connected again.
            normal = SettingsStore.NONE;
            return false;
        }
        if (Math.abs(volume() - lastSet) > tolerance(output)) {
            store.clearVolume(output);
            normal = SettingsStore.NONE;
            return false;
        }
        return true;
    }

    private void setLowered(int volume) {
        if (volume != lastSet) {
            store.saveVolume(output, normal, volume);
            lastSet = volume;
            setVolume(volume);
        }
    }

    /** Puts the normal volume back, unless the user has chosen another one. */
    private void restoreNow() {
        if (stillOurs()) {
            setVolume(normal);
            store.clearVolume(output);
            normal = SettingsStore.NONE;
        }
    }

    private int volume() {
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
    }

    private void setVolume(int volume) {
        // No flags: no volume bar on the screen and no sound.
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
    }

    private int currentOutput() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            List<AudioDeviceInfo> devices = audioManager.getAudioDevicesForAttributes(MEDIA);
            if (!devices.isEmpty()) {
                return devices.get(0).getType();
            }
        }
        AudioDeviceInfo[] devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        for (int type : OUTPUTS) {
            for (AudioDeviceInfo device : devices) {
                if (device.getType() == type) {
                    return type;
                }
            }
        }
        return AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
    }

    /** Bluetooth earphones may round the volume to their own steps. */
    private static int tolerance(int output) {
        return output == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                || output == AudioDeviceInfo.TYPE_BLE_HEADSET ? 1 : 0;
    }

    private void onFocusChange(int change) {
        // A permanent loss means the user pressed play somewhere. Short losses,
        // such as a notification sound, end by themselves.
        if (change == AudioManager.AUDIOFOCUS_LOSS && holding) {
            holding = false;
            if (onTakenOver != null) {
                onTakenOver.run();
            }
        }
    }
}
