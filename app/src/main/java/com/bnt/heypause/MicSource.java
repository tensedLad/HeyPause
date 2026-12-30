package com.bnt.heypause;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Build;

import androidx.annotation.RequiresApi;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/**
 * Reads audio from the earphone mic or the phone mic, never a Bluetooth mic.
 * Opening a Bluetooth mic would switch music to low call quality.
 */
final class MicSource implements Closeable {

    /** Best mic first. */
    private static final int[] ALLOWED_TYPES = {
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BUILTIN_MIC,
    };

    /** Room for about half a second, so a short delay loses no audio. */
    private static final int BUFFER_BYTES = ModeConfig.FRAME_SAMPLES * 2 * 16;

    private final AudioRecord record;
    private String name;
    private volatile boolean silenced;

    private MicSource(AudioRecord record, AudioDeviceInfo device) {
        this.record = record;
        this.name = nameOf(device);
    }

    /** Opens the best mic. The caller must already hold RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    static MicSource open(Context context) throws IOException {
        AudioDeviceInfo device = chooseMic(context.getSystemService(AudioManager.class));
        if (device == null) {
            throw new IOException("No phone or wired earphone mic was found");
        }

        int minimum = AudioRecord.getMinBufferSize(ModeConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord record;
        try {
            record = new AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(ModeConfig.SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build())
                    .setBufferSizeInBytes(Math.max(minimum, BUFFER_BYTES))
                    .build();
        } catch (UnsupportedOperationException | IllegalArgumentException error) {
            throw new IOException("The mic could not be opened", error);
        }

        MicSource source = new MicSource(record, device);
        try {
            if (!record.setPreferredDevice(device)) {
                throw new IOException("Android did not accept the chosen mic");
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                source.watchSilencing();
            }
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IOException("The mic did not start. Another app may be using it");
            }
            return source;
        } catch (IOException | RuntimeException error) {
            source.close();
            throw error;
        }
    }

    /** Fills the whole frame. Blocks until the audio has arrived. */
    void read(short[] frame) throws IOException {
        int done = 0;
        while (done < frame.length) {
            int count = record.read(frame, done, frame.length - done);
            if (count <= 0) {
                throw new IOException("The mic stopped working (code " + count + ")");
            }
            done += count;
        }
    }

    /** Checks which mic Android really uses. It can change when earphones are unplugged. */
    void checkRoute() throws IOException {
        AudioDeviceInfo device = record.getRoutedDevice();
        if (device == null) {
            return;
        }
        if (isBluetooth(device.getType())) {
            throw new IOException("Stopped, because Android switched to a Bluetooth mic");
        }
        name = nameOf(device);
    }

    /** True when Android gives this app silence because another app has the mic. */
    boolean isSilenced() {
        return silenced;
    }

    /** Short name for the screen and the test log. */
    String name() {
        return name;
    }

    @Override
    public void close() {
        record.release();
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private void watchSilencing() {
        record.registerAudioRecordingCallback(Runnable::run,
                new AudioManager.AudioRecordingCallback() {
                    @Override
                    public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                        for (AudioRecordingConfiguration config : configs) {
                            if (config.getClientAudioSessionId() == record.getAudioSessionId()) {
                                silenced = config.isClientSilenced();
                            }
                        }
                    }
                });
    }

    private static AudioDeviceInfo chooseMic(AudioManager audioManager) {
        AudioDeviceInfo[] devices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS);
        for (int type : ALLOWED_TYPES) {
            for (AudioDeviceInfo device : devices) {
                if (device.getType() == type) {
                    return device;
                }
            }
        }
        return null;
    }

    private static boolean isBluetooth(int type) {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                || type == AudioDeviceInfo.TYPE_BLE_HEADSET;
    }

    private static String nameOf(AudioDeviceInfo device) {
        switch (device.getType()) {
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                return "wired earphone mic";
            case AudioDeviceInfo.TYPE_USB_HEADSET:
                return "USB-C earphone mic";
            case AudioDeviceInfo.TYPE_BUILTIN_MIC:
                return "phone mic";
            default:
                return "other mic (type " + device.getType() + ")";
        }
    }
}
