package com.bnt.heypause;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Saves small values on the phone.
 *
 * <p>For now only the music volume while HeyPause has it lowered. If the app is
 * killed at that moment, the normal volume can be put back later. Android keeps
 * a separate volume for each output, such as wired or Bluetooth, and so does this.
 */
final class SettingsStore {

    static final int NONE = -1;

    private static final String NORMAL = "normal_volume_";
    private static final String LOWERED = "lowered_volume_";

    private final SharedPreferences preferences;

    SettingsStore(Context context) {
        preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    void saveVolume(int output, int normal, int lowered) {
        preferences.edit().putInt(NORMAL + output, normal).putInt(LOWERED + output, lowered).apply();
    }

    void clearVolume(int output) {
        preferences.edit().remove(NORMAL + output).remove(LOWERED + output).apply();
    }

    /** The user's own volume, or NONE when nothing was left lowered. */
    int normalVolume(int output) {
        return preferences.getInt(NORMAL + output, NONE);
    }

    /** The last volume HeyPause set itself. */
    int loweredVolume(int output) {
        return preferences.getInt(LOWERED + output, NONE);
    }
}
