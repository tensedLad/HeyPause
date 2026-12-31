package com.bnt.heypause;

import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.konovalov.vad.silero.Vad;
import com.konovalov.vad.silero.VadSilero;
import com.konovalov.vad.silero.config.FrameSize;
import com.konovalov.vad.silero.config.Mode;
import com.konovalov.vad.silero.config.SampleRate;

/** Phase 0: checks that the Silero speech model loads and runs on this phone. */
public class MainActivity extends AppCompatActivity {

    private static final int FRAME_SAMPLES = 512;

    private TextView statusText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        MusicController.get(this).recover();

        statusText = findViewById(R.id.statusText);
        TextView versionText = findViewById(R.id.versionText);
        versionText.setText(getString(R.string.version_label, BuildConfig.VERSION_NAME));

        // Loading the model reads about 2 MB, so keep it off the main thread.
        Context appContext = getApplicationContext();
        new Thread(() -> {
            String message = checkSilero(appContext);
            runOnUiThread(() -> statusText.setText(message));
        }, "silero-check").start();
    }

    private static String checkSilero(Context context) {
        // Throwable, not Exception: a missing native library throws an Error.
        try (VadSilero vad = Vad.builder()
                .setContext(context)
                .setSampleRate(SampleRate.SAMPLE_RATE_16K)
                .setFrameSize(FrameSize.FRAME_SIZE_512)
                .setMode(Mode.NORMAL)
                .setSpeechDurationMs(50)
                .setSilenceDurationMs(300)
                .build()) {
            // One silent frame proves the model runs, not only that it opens.
            vad.isSpeech(new short[FRAME_SAMPLES]);
            return context.getString(R.string.silero_loaded);
        } catch (Throwable error) {
            return context.getString(R.string.silero_failed, Log.getStackTraceString(error));
        }
    }
}
