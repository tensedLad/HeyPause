package com.bnt.heypause;

import android.content.Context;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;

import java.util.List;

/** Knows whether music is playing in any app. Needs no permission. */
final class MusicWatcher {

    private final AudioManager audioManager;
    private final Handler handler;
    private final AudioManager.AudioPlaybackCallback callback;

    /** @param onChange runs on the handler when any app starts or stops playing */
    MusicWatcher(Context context, Handler handler, Runnable onChange) {
        this.audioManager = context.getSystemService(AudioManager.class);
        this.handler = handler;
        this.callback = new AudioManager.AudioPlaybackCallback() {
            @Override
            public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                onChange.run();
            }
        };
    }

    void start() {
        audioManager.registerAudioPlaybackCallback(callback, handler);
    }

    void stop() {
        audioManager.unregisterAudioPlaybackCallback(callback);
    }

    /** Cheap enough to ask a few times a second. Some phones report changes late. */
    boolean isPlaying() {
        return audioManager.isMusicActive();
    }
}
