package com.bnt.heypause;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.ObjIntConsumer;
import java.util.function.ToIntFunction;

/** Debug builds only. Shows live detection, changes its numbers and shares the logs. */
public class TestActivity extends AppCompatActivity {

    private static final long REFRESH_MS = 100;

    /** One detection number that can be changed while listening. */
    private static final class Slider {
        final String label;
        final String unit;
        final int min;
        final int max;
        final int step;
        final ToIntFunction<ModeConfig> get;
        final ObjIntConsumer<ModeConfig> set;

        Slider(String label, String unit, int min, int max, int step,
                ToIntFunction<ModeConfig> get, ObjIntConsumer<ModeConfig> set) {
            this.label = label;
            this.unit = unit;
            this.min = min;
            this.max = max;
            this.step = step;
            this.get = get;
            this.set = set;
        }
    }

    private static final Slider[] SLIDERS = {
            new Slider("Margin above background", "dB", 0, 30, 1,
                    c -> c.marginDb, (c, v) -> c.marginDb = v),
            new Slider("Hold time", "ms", 100, 2_000, 100,
                    c -> c.holdMs, (c, v) -> c.holdMs = v),
            new Slider("Speech needed in hold time", "%", 10, 100, 5,
                    c -> c.holdPercent, (c, v) -> c.holdPercent = v),
            new Slider("Speech needed to pause", "ms", 500, 5_000, 100,
                    c -> c.pauseSpeechMs, (c, v) -> c.pauseSpeechMs = v),
            new Slider("...within this time", "ms", 1_000, 10_000, 500,
                    c -> c.pauseWindowMs, (c, v) -> c.pauseWindowMs = v),
            new Slider("Quiet time after DUCKED", "ms", 500, 10_000, 500,
                    c -> c.duckedQuietMs, (c, v) -> c.duckedQuietMs = v),
            new Slider("Quiet time after PAUSED", "ms", 500, 20_000, 500,
                    c -> c.pausedQuietMs, (c, v) -> c.pausedQuietMs = v),
            new Slider("Ignore speech after pressing play", "ms", 0, 30_000, 1_000,
                    c -> c.ignoreAfterPlayMs, (c, v) -> c.ignoreAfterPlayMs = v),
            new Slider("Quieter volume", "% of normal", 10, 90, 10,
                    c -> c.quieterPercent, (c, v) -> c.quieterPercent = v),
            new Slider("Fade down", "ms", 0, 5_000, 250,
                    c -> c.fadeDownMs, (c, v) -> c.fadeDownMs = v),
            new Slider("Fade up", "ms", 0, 10_000, 500,
                    c -> c.fadeUpMs, (c, v) -> c.fadeUpMs = v),
            new Slider("Background looks back", "s", 5, 60, 5,
                    c -> c.backgroundSeconds, (c, v) -> c.backgroundSeconds = v),
            new Slider("Background percentile", "%", 5, 50, 5,
                    c -> c.backgroundPercentile, (c, v) -> c.backgroundPercentile = v),
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refresh;
    private final List<Runnable> sliderUpdates = new ArrayList<>();

    private ActivityResultLauncher<String[]> permissionRequest;
    private TextView stateText;
    private TextView waitingText;
    private TextView problemText;
    private TextView liveText;
    private Button startStopButton;
    private Button falseTriggerButton;
    private Button missedButton;
    private Button resumeButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_test);
        MusicController.get(this).recover();

        permissionRequest = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(), results -> {
                    // Listening works without the notification permission.
                    if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
                        ListenService.start(this);
                    } else {
                        Toast.makeText(this, R.string.test_mic_denied, Toast.LENGTH_LONG).show();
                    }
                });

        stateText = findViewById(R.id.stateText);
        waitingText = findViewById(R.id.waitingText);
        problemText = findViewById(R.id.problemText);
        liveText = findViewById(R.id.liveText);
        startStopButton = findViewById(R.id.startStopButton);
        falseTriggerButton = findViewById(R.id.falseTriggerButton);
        missedButton = findViewById(R.id.missedButton);
        resumeButton = findViewById(R.id.resumeButton);

        startStopButton.setOnClickListener(view -> startOrStop());
        falseTriggerButton.setOnClickListener(view -> mark(ListenService.MARK_FALSE_TRIGGER));
        missedButton.setOnClickListener(view -> mark(ListenService.MARK_MISSED));
        resumeButton.setOnClickListener(view -> ListenService.resumeMusic(this));
        findViewById(R.id.shareButton).setOnClickListener(view -> chooseLog());
        findViewById(R.id.resetButton).setOnClickListener(
                view -> useMode(ListenService.config().mode));

        addSliders();
        setUpSpinners();

        TextView versionText = findViewById(R.id.versionText);
        versionText.setText(getString(R.string.version_label, BuildConfig.VERSION_NAME));
    }

    @Override
    protected void onStart() {
        super.onStart();
        refresh();
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(refresh);
        super.onStop();
    }

    // ---- Live numbers ----

    private void refresh() {
        boolean running = ListenService.isRunning();
        ListenService.Frame frame = ListenService.latest();

        DecisionEngine.State state = ListenService.state();

        if (!running) {
            stateText.setText(R.string.test_stopped);
        } else if (state == DecisionEngine.State.OFF) {
            stateText.setText(R.string.test_starting);
        } else {
            stateText.setText(state.name());
        }
        waitingText.setText(ListenService.isEarphonesConnected()
                ? R.string.test_waiting : R.string.state_no_earphones);
        waitingText.setVisibility(running && state == DecisionEngine.State.WAITING
                ? View.VISIBLE : View.GONE);

        String problem = ListenService.problem();
        problemText.setText(problem);
        problemText.setVisibility(problem.isEmpty() ? View.GONE : View.VISIBLE);

        liveText.setText(frame == null ? "" : describe(frame));

        startStopButton.setText(running ? R.string.test_stop : R.string.test_start);
        falseTriggerButton.setEnabled(running);
        missedButton.setEnabled(running);
        resumeButton.setEnabled(running);

        handler.postDelayed(refresh, REFRESH_MS);
    }

    private static String describe(ListenService.Frame frame) {
        return String.format(Locale.US,
                "Level        %6.1f dB%n"
                        + "Background   %6.1f dB%n"
                        + "Difference   %6.1f dB%n"
                        + "Speech       %s%n"
                        + "Near speech  %s%n"
                        + "Music        %s%n"
                        + "Triggers     %d (paused %d)%n"
                        + "Time         %d:%02d%n"
                        + "Longest gap  %d ms%n"
                        + "Mic          %s",
                frame.levelDb, frame.backgroundDb, frame.levelDb - frame.backgroundDb,
                frame.vadSpeech ? "YES" : "no",
                frame.nearSpeech ? "YES" : "no",
                frame.musicPlaying ? "playing" : "not playing",
                frame.triggers, frame.pauses,
                frame.timeMs / 60_000, frame.timeMs / 1_000 % 60,
                frame.longestGapMs, frame.mic);
    }

    // ---- Buttons ----

    private void startOrStop() {
        if (ListenService.isRunning()) {
            ListenService.stop(this);
            return;
        }
        List<String> missing = new ArrayList<>();
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            missing.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (missing.isEmpty()) {
            ListenService.start(this);
        } else {
            permissionRequest.launch(missing.toArray(new String[0]));
        }
    }

    private boolean hasPermission(String permission) {
        return ContextCompat.checkSelfPermission(this, permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void mark(String mark) {
        ListenService.mark(this, mark);
        Toast.makeText(this, R.string.test_marked, Toast.LENGTH_SHORT).show();
    }

    private void chooseLog() {
        File[] logs = TestLogger.logs(this);
        if (logs.length == 0) {
            Toast.makeText(this, R.string.test_no_logs, Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[logs.length];
        for (int i = 0; i < logs.length; i++) {
            names[i] = logs[i].getName() + "\n"
                    + Formatter.formatShortFileSize(this, logs[i].length());
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.test_choose_log)
                .setItems(names, (dialog, which) -> share(logs[which]))
                .show();
    }

    private void share(File log) {
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", log);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/csv")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(log.getName(), uri));
        startActivity(Intent.createChooser(send, getString(R.string.test_share)));
    }

    // ---- Settings ----

    private void useMode(ModeConfig.Mode mode) {
        ListenService.setConfig(ModeConfig.forMode(mode));
        for (Runnable update : sliderUpdates) {
            update.run();
        }
    }

    private void setUpSpinners() {
        ModeConfig.Mode[] modes = ModeConfig.Mode.values();
        Spinner modeSpinner = findViewById(R.id.modeSpinner);
        modeSpinner.setSelection(ListenService.config().mode.ordinal());
        onSelected(modeSpinner, position -> {
            // Also called once when the screen opens. Keep changed numbers then.
            if (modes[position] != ListenService.config().mode) {
                useMode(modes[position]);
            }
        });

        MicChooser.Choice[] choices = MicChooser.Choice.values();
        Spinner micSpinner = findViewById(R.id.micSpinner);
        micSpinner.setSelection(ListenService.micChoice().ordinal());
        onSelected(micSpinner, position -> ListenService.setMicChoice(choices[position]));

        Spinner placeSpinner = findViewById(R.id.placeSpinner);
        onSelected(placeSpinner, position ->
                TestLogger.place = placeSpinner.getItemAtPosition(position).toString());

        Spinner positionSpinner = findViewById(R.id.positionSpinner);
        onSelected(positionSpinner, position ->
                TestLogger.phonePosition = positionSpinner.getItemAtPosition(position).toString());
        select(placeSpinner, TestLogger.place);
        select(positionSpinner, TestLogger.phonePosition);
    }

    private static void select(Spinner spinner, String value) {
        for (int i = 0; i < spinner.getCount(); i++) {
            if (spinner.getItemAtPosition(i).toString().equals(value)) {
                spinner.setSelection(i);
            }
        }
    }

    private static void onSelected(Spinner spinner, IntConsumer action) {
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                action.accept(position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void addSliders() {
        ViewGroup container = findViewById(R.id.sliders);
        for (Slider slider : SLIDERS) {
            View row = LayoutInflater.from(this).inflate(R.layout.item_slider, container, false);
            TextView label = row.findViewById(R.id.sliderLabel);
            SeekBar bar = row.findViewById(R.id.sliderBar);
            bar.setContentDescription(slider.label);
            bar.setMax((slider.max - slider.min) / slider.step);

            Runnable update = () -> {
                int value = slider.get.applyAsInt(ListenService.config());
                bar.setProgress((value - slider.min) / slider.step);
                label.setText(getString(R.string.test_slider, slider.label, value, slider.unit));
            };
            update.run();
            sliderUpdates.add(update);

            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        ModeConfig changed = ListenService.config().copy();
                        slider.set.accept(changed, slider.min + progress * slider.step);
                        ListenService.setConfig(changed);
                        update.run();
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
            container.addView(row);
        }
    }
}
