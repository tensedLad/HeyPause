package com.bnt.heypause;

import android.content.Context;

import com.konovalov.vad.silero.Vad;
import com.konovalov.vad.silero.VadSilero;
import com.konovalov.vad.silero.config.FrameSize;
import com.konovalov.vad.silero.config.Mode;
import com.konovalov.vad.silero.config.SampleRate;

import java.io.Closeable;

/** Wraps the Silero speech model. Runs only on the phone. */
final class SpeechDetector implements Closeable {

    private final Context context;
    private boolean strict;
    private VadSilero vad;

    /** @param strict true for noisy places, where Silero must be very sure */
    SpeechDetector(Context context, boolean strict) {
        this.context = context;
        this.strict = strict;
        this.vad = load(context, strict);
    }

    /** Loads the model again only when the setting really changes. */
    void setStrict(boolean strict) {
        if (strict == this.strict) {
            return;
        }
        VadSilero replacement = load(context, strict);
        vad.close();
        vad = replacement;
        this.strict = strict;
    }

    boolean isSpeech(short[] frame) {
        return vad.isSpeech(frame);
    }

    @Override
    public void close() {
        vad.close();
    }

    private static VadSilero load(Context context, boolean strict) {
        return Vad.builder()
                .setContext(context)
                .setSampleRate(SampleRate.SAMPLE_RATE_16K)
                .setFrameSize(FrameSize.FRAME_SIZE_512)
                .setMode(strict ? Mode.VERY_AGGRESSIVE : Mode.NORMAL)
                .setSpeechDurationMs(ModeConfig.VAD_SPEECH_MS)
                .setSilenceDurationMs(ModeConfig.VAD_SILENCE_MS)
                .build();
    }
}
