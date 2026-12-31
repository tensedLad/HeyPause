package com.bnt.heypause;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import java.util.List;

/** Knows where music comes out: earphones or the phone's speaker. */
final class AudioOutput {

    private static final AudioAttributes MEDIA = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build();

    /** Most likely first, for older Android versions that do not say which one is used. */
    private static final int[] EARPHONES = {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    };

    private AudioOutput() {
    }

    /** The {@link AudioDeviceInfo} type that music uses now. */
    static int current(AudioManager audioManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            List<AudioDeviceInfo> devices = audioManager.getAudioDevicesForAttributes(MEDIA);
            if (!devices.isEmpty()) {
                return devices.get(0).getType();
            }
        }
        AudioDeviceInfo[] devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        for (int type : EARPHONES) {
            for (AudioDeviceInfo device : devices) {
                if (device.getType() == type) {
                    return type;
                }
            }
        }
        return AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
    }

    /** Bluetooth speakers look the same as Bluetooth earphones to Android. */
    static boolean isEarphones(int type) {
        for (int earphones : EARPHONES) {
            if (type == earphones) {
                return true;
            }
        }
        return false;
    }

    static boolean isBluetooth(int type) {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                || type == AudioDeviceInfo.TYPE_BLE_HEADSET;
    }
}
