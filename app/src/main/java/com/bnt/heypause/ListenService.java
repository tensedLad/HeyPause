package com.bnt.heypause;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import java.io.IOException;

/**
 * Keeps listening in the background, including with the screen off.
 *
 * <p>Audio stays in one small memory buffer that the next frame overwrites. It is
 * never saved or sent. Phase 1 only decides what it would do. It does not touch
 * the music yet.
 */
public class ListenService extends Service {

    static final String MARK_FALSE_TRIGGER = "false_trigger";
    static final String MARK_MISSED = "missed_it";

    private static final String ACTION_START = "com.bnt.heypause.START";
    private static final String ACTION_STOP = "com.bnt.heypause.STOP";
    private static final String ACTION_USER_PLAY = "com.bnt.heypause.USER_PLAY";
    private static final String ACTION_MARK = "com.bnt.heypause.MARK";
    private static final String EXTRA_MARK = "mark";

    private static final String CHANNEL_ID = "listening";
    private static final int NOTIFICATION_ID = 1;

    /** Calls and the mic route are checked about once a second. */
    private static final int CHECK_EVERY_FRAMES = 32;
    private static final long STOP_TIMEOUT_MS = 1_000;

    /** Everything known about one frame. Numbers only, never audio. */
    static final class Frame {
        final long timeMs;
        final ModeConfig config;
        final String mic;
        final float levelDb;
        final float backgroundDb;
        final boolean vadSpeech;
        final boolean nearSpeech;
        final DecisionEngine.State state;
        final int triggers;
        final int pauses;
        final long longestGapMs;

        Frame(long timeMs, ModeConfig config, String mic, float levelDb, float backgroundDb,
                boolean vadSpeech, DecisionEngine engine, long longestGapMs) {
            this.timeMs = timeMs;
            this.config = config;
            this.mic = mic;
            this.levelDb = levelDb;
            this.backgroundDb = backgroundDb;
            this.vadSpeech = vadSpeech;
            this.nearSpeech = engine.isNearSpeech();
            this.state = engine.state();
            this.triggers = engine.triggerCount();
            this.pauses = engine.pauseCount();
            this.longestGapMs = longestGapMs;
        }
    }

    /** Receives every frame. Only the debug build sets one, for the test log. */
    interface Listener {
        void onStarted();

        void onFrame(Frame frame);

        void onMark(String mark);

        void onStopped();
    }

    private static volatile Listener listener;
    private static volatile ModeConfig config = ModeConfig.forMode(ModeConfig.Mode.NORMAL);
    private static volatile Frame latest;
    private static volatile boolean running;
    private static volatile String problem = "";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object engineLock = new Object();
    private final DecisionEngine engine = new DecisionEngine(config);

    /** The thread that owns the mic, or null when stopped. */
    private volatile Thread worker;

    // ---- Used by the screens ----

    static void start(Context context) {
        ContextCompat.startForegroundService(context, intent(context, ACTION_START));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, ListenService.class));
    }

    /** The user wants the music back. */
    static void userPlay(Context context) {
        if (running) {
            context.startService(intent(context, ACTION_USER_PLAY));
        }
    }

    static void mark(Context context, String mark) {
        if (running) {
            context.startService(intent(context, ACTION_MARK).putExtra(EXTRA_MARK, mark));
        }
    }

    static boolean isRunning() {
        return running;
    }

    /** The newest frame, or null when nothing has been heard yet. */
    static Frame latest() {
        return latest;
    }

    /** Why listening stopped or is on hold. Empty when all is well. */
    static String problem() {
        return problem;
    }

    static ModeConfig config() {
        return config;
    }

    /** Takes effect on the next frame, also while listening. */
    static void setConfig(ModeConfig newConfig) {
        config = newConfig;
    }

    static void setListener(Listener newListener) {
        listener = newListener;
    }

    // ---- Service ----

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_START.equals(action)) {
            startListening();
        } else if (ACTION_STOP.equals(action)) {
            stopListening();
        } else if (ACTION_USER_PLAY.equals(action)) {
            synchronized (engineLock) {
                engine.onUserPlay();
            }
        } else if (ACTION_MARK.equals(action)) {
            Listener current = listener;
            if (worker != null && current != null) {
                current.onMark(intent.getStringExtra(EXTRA_MARK));
            }
        }
        if (worker == null) {
            stopSelf();
        }
        // Android does not let a mic service restart itself in the background.
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopListening();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startListening() {
        createChannel();
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID,
                    notification(engine.state()),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } catch (SecurityException | IllegalStateException error) {
            problem = "Android did not allow the mic service to start: " + error.getMessage();
            return;
        }
        if (worker != null) {
            return;
        }
        problem = "";
        latest = null;
        running = true;
        Thread thread = new Thread(this::listen, "mic");
        worker = thread;
        thread.start();
    }

    /** Safe to call more than once. */
    private void stopListening() {
        Thread thread = worker;
        if (thread == null) {
            return;
        }
        worker = null;
        try {
            // Normally one frame, 32 ms. Waiting keeps the log and mic in order.
            thread.join(STOP_TIMEOUT_MS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
        running = false;
        problem = "";
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
    }

    // ---- Mic thread ----

    private void listen() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        Listener current = listener;
        if (current != null) {
            current.onStarted();
        }
        ModeConfig first = config;
        try (SpeechDetector detector = new SpeechDetector(this, first.strictVad);
                MicSource mic = MicSource.open(this)) {
            listenLoop(mic, detector, first, current);
        } catch (IOException error) {
            Thread self = Thread.currentThread();
            mainHandler.post(() -> {
                if (worker == self) {
                    stopListening();
                    problem = error.getMessage();
                    stopSelf();
                }
            });
        } finally {
            synchronized (engineLock) {
                engine.stop();
            }
            if (current != null) {
                current.onStopped();
            }
        }
    }

    /** Runs until stopped. */
    private void listenLoop(MicSource mic, SpeechDetector detector, ModeConfig first,
            Listener current) throws IOException {
        AudioManager audioManager = getSystemService(AudioManager.class);
        ModeConfig active = first;
        NoiseTracker noise = new NoiseTracker(active);
        short[] samples = new short[ModeConfig.FRAME_SAMPLES];

        synchronized (engineLock) {
            engine.setConfig(active);
            // Phase 1 listens all the time. Phase 2 will use the real music state.
            engine.setMusicPlaying(true);
            engine.start();
        }

        long startedAt = SystemClock.elapsedRealtime();
        long previousFrameAt = 0;
        long longestGapMs = 0;
        boolean inCall = false;
        DecisionEngine.State shownState = null;

        for (int count = 0; worker == Thread.currentThread(); count++) {
            mic.read(samples);

            long now = SystemClock.elapsedRealtime();
            if (previousFrameAt != 0) {
                longestGapMs = Math.max(longestGapMs, now - previousFrameAt);
            }
            previousFrameAt = now;

            if (count % CHECK_EVERY_FRAMES == 0) {
                mic.checkRoute();
                int audioMode = audioManager.getMode();
                inCall = audioMode != AudioManager.MODE_NORMAL
                        && audioMode != AudioManager.MODE_RINGTONE;
            }

            ModeConfig wanted = config;
            if (wanted != active) {
                detector.setStrict(wanted.strictVad);
                if (wanted.backgroundSeconds != active.backgroundSeconds
                        || wanted.backgroundPercentile != active.backgroundPercentile) {
                    noise = new NoiseTracker(wanted);
                }
                active = wanted;
                synchronized (engineLock) {
                    engine.setConfig(active);
                }
            }

            boolean silenced = mic.isSilenced();
            boolean suspended = inCall || silenced;
            float level = NoiseTracker.levelDb(samples);
            boolean speech = false;
            if (!suspended) {
                noise.add(level);
                speech = detector.isSpeech(samples);
            }

            Frame frame;
            synchronized (engineLock) {
                engine.setSuspended(suspended);
                engine.onFrame(speech, level, noise.backgroundDb(), noise.isReady());
                frame = new Frame(now - startedAt, active, mic.name(), level,
                        noise.backgroundDb(), speech, engine, longestGapMs);
            }

            problem = inCall ? "On hold: a call is active"
                    : silenced ? "On hold: another app is using the mic" : "";
            latest = frame;
            if (current != null) {
                current.onFrame(frame);
            }
            if (frame.state != shownState) {
                shownState = frame.state;
                getSystemService(NotificationManager.class)
                        .notify(NOTIFICATION_ID, notification(shownState));
            }
        }
    }

    // ---- Notification ----

    private void createChannel() {
        // Default importance keeps the buttons on the lock screen. No sound or vibration.
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.channel_listening), NotificationManager.IMPORTANCE_DEFAULT);
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    private Notification notification(DecisionEngine.State state) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(textFor(state)))
                .setContentText(getString(R.string.notification_privacy))
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setShowWhen(false)
                .addAction(0, getString(R.string.action_stop), pending(1, ACTION_STOP, null));

        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open != null) {
            builder.setContentIntent(PendingIntent.getActivity(this, 0, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }

        // Android shows three buttons at most, so test builds swap in the marks.
        if (BuildConfig.DEBUG) {
            builder.addAction(0, getString(R.string.action_false_trigger),
                    pending(2, ACTION_MARK, MARK_FALSE_TRIGGER));
            builder.addAction(0, getString(R.string.action_missed),
                    pending(3, ACTION_MARK, MARK_MISSED));
        } else {
            builder.addAction(0, getString(R.string.action_resume),
                    pending(4, ACTION_USER_PLAY, null));
        }
        return builder.build();
    }

    private static int textFor(DecisionEngine.State state) {
        switch (state) {
            case OFF:
                return R.string.state_off;
            case WAITING:
                return R.string.state_waiting;
            case DUCKED:
                return R.string.state_ducked;
            case PAUSED:
                return R.string.state_paused;
            case SUSPENDED:
                return R.string.state_suspended;
            case LISTENING:
            default:
                return R.string.state_listening;
        }
    }

    private PendingIntent pending(int requestCode, String action, String mark) {
        Intent intent = intent(this, action);
        if (mark != null) {
            intent.putExtra(EXTRA_MARK, mark);
        }
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static Intent intent(Context context, String action) {
        return new Intent(context, ListenService.class).setAction(action);
    }
}
