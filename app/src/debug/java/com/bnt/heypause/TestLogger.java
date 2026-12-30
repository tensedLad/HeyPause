package com.bnt.heypause;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.util.Log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;

/**
 * Debug builds only. Writes one CSV per test in the app's private folder.
 * Numbers only, never audio.
 */
final class TestLogger implements ListenService.Listener {

    private static final String TAG = "TestLogger";
    private static final String HEADER = "time_ms,place,mode,earphone_type,mic_used,"
            + "phone_position,level_db,background_db,vad_speech,near_speech,state,user_mark\n";

    /** About one second. */
    private static final int FLUSH_EVERY_FRAMES = 32;

    /** Set by the test screen. */
    static volatile String place = "";
    static volatile String phonePosition = "";

    private final Context context;
    private BufferedWriter writer;
    private ListenService.Frame lastFrame;
    private ModeConfig lastConfig;
    private String earphones = "";
    private int frameCount;

    TestLogger(Context context) {
        this.context = context;
    }

    /** Saved tests, newest first. */
    static File[] logs(Context context) {
        File[] files = folder(context).listFiles((dir, name) -> name.endsWith(".csv"));
        if (files == null) {
            return new File[0];
        }
        Arrays.sort(files, Collections.reverseOrder());
        return files;
    }

    @Override
    public synchronized void onStarted() {
        lastFrame = null;
        lastConfig = null;
        frameCount = 0;
        String time = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        try {
            File folder = folder(context);
            Files.createDirectories(folder.toPath());
            writer = Files.newBufferedWriter(
                    new File(folder, "heypause-" + time + ".csv").toPath(), StandardCharsets.UTF_8);
            writer.write(HEADER);
        } catch (IOException error) {
            giveUp(error);
        }
    }

    @Override
    public synchronized void onFrame(ListenService.Frame frame) {
        if (frameCount % FLUSH_EVERY_FRAMES == 0) {
            earphones = earphoneType();
        }
        lastFrame = frame;
        // The numbers in use are logged at the start and whenever a slider moves.
        String mark = "";
        if (frame.config != lastConfig) {
            lastConfig = frame.config;
            mark = "settings: " + frame.config.describe();
        }
        write(frame, mark);
        frameCount++;
        if (frameCount % FLUSH_EVERY_FRAMES == 0) {
            flush();
        }
    }

    @Override
    public synchronized void onMark(String mark) {
        // Its own row, so a mark is kept even when no frames arrive.
        if (lastFrame != null) {
            write(lastFrame, mark);
            flush();
        }
    }

    @Override
    public synchronized void onStopped() {
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException error) {
                Log.e(TAG, "Could not close the log", error);
            }
            writer = null;
        }
    }

    private void write(ListenService.Frame frame, String mark) {
        if (writer == null) {
            return;
        }
        try {
            writer.write(frame.timeMs
                    + "," + place
                    + "," + frame.config.mode.name().toLowerCase(Locale.US)
                    + "," + earphones
                    + "," + frame.mic
                    + "," + phonePosition
                    + String.format(Locale.US, ",%.1f,%.1f,", frame.levelDb, frame.backgroundDb)
                    + (frame.vadSpeech ? 1 : 0)
                    + "," + (frame.nearSpeech ? 1 : 0)
                    + "," + frame.state
                    + "," + mark + "\n");
        } catch (IOException error) {
            giveUp(error);
        }
    }

    private void flush() {
        if (writer == null) {
            return;
        }
        try {
            writer.flush();
        } catch (IOException error) {
            giveUp(error);
        }
    }

    private void giveUp(IOException error) {
        Log.e(TAG, "Logging stopped", error);
        writer = null;
    }

    private String earphoneType() {
        AudioManager audioManager = context.getSystemService(AudioManager.class);
        for (AudioDeviceInfo device : audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            switch (device.getType()) {
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                    return "wired with mic";
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                    return "wired without mic";
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                    return "USB-C";
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                case AudioDeviceInfo.TYPE_BLE_HEADSET:
                    return "Bluetooth";
                default:
                    break;
            }
        }
        return "none";
    }

    private static File folder(Context context) {
        return new File(context.getFilesDir(), "logs");
    }
}
