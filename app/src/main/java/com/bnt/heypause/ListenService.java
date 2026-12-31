package com.bnt.heypause;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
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
 * never saved or sent. The mic is open only while music plays or is paused by HeyPause.
 */
public class ListenService extends Service {

    static final String MARK_FALSE_TRIGGER = "false_trigger";
    static final String MARK_MISSED = "missed_it";
    private static final String MARK_RESUME = "resume_tapped";
    private static final String MARK_USER_PLAY = "user_pressed_play";

    private static final String ACTION_START = "com.bnt.heypause.START";
    private static final String ACTION_STOP = "com.bnt.heypause.STOP";
    private static final String ACTION_RESUME = "com.bnt.heypause.RESUME";
    private static final String ACTION_MARK = "com.bnt.heypause.MARK";
    private static final String EXTRA_MARK = "mark";

    private static final String CHANNEL_ID = "listening";
    private static final int NOTIFICATION_ID = 1;

    /** Calls and the mic route are checked about once a second. */
    private static final int CHECK_EVERY_FRAMES = 32;
    /** Music is checked about four times a second. */
    private static final int CHECK_MUSIC_EVERY_FRAMES = 8;
    /** Checks in a row without earphones before believing it. Switching takes a moment. */
    private static final int LOST_AFTER_CHECKS = 3;
    private static final int MIC_ATTEMPTS = 5;
    private static final long MIC_RETRY_MS = 400;
    private static final long WAIT_FOR_MUSIC_MS = 1_000;
    private static final long RESUME_WAIT_MS = 1_500;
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
        final boolean musicPlaying;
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
            this.musicPlaying = engine.isMusicPlaying();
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
    private static volatile MicChooser.Choice micChoice = MicChooser.Choice.AUTO;
    private static volatile boolean earphonesConnected;
    private static volatile Frame latest;
    private static volatile DecisionEngine.State state = DecisionEngine.State.OFF;
    private static volatile boolean running;
    private static volatile String problem = "";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object engineLock = new Object();
    private final DecisionEngine engine = new DecisionEngine(config);
    private final Runnable pressPlayIfStillQuiet = this::pressPlayIfStillQuiet;
    private MusicController music;
    private MusicWatcher watcher;

    /** The thread that owns the mic, or null when stopped. */
    private volatile Thread worker;

    /** Set when earphones are plugged in or out, so that the mic is chosen again. */
    private volatile boolean devicesChanged;
    private AudioManager audioManager;

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] devices) {
            devicesChanged = true;
            onPlaybackChanged();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) {
            devicesChanged = true;
        }
    };

    // Used only by the mic thread.
    private ModeConfig activeConfig;
    private long startedAt;
    private long longestGapMs;
    private int micFailures;
    private final MicChooser micChooser = new MicChooser();

    // ---- Used by the screens ----

    static void start(Context context) {
        ContextCompat.startForegroundService(context, intent(context, ACTION_START));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, ListenService.class));
    }

    /** The user wants the music back. */
    static void resumeMusic(Context context) {
        if (running) {
            context.startService(intent(context, ACTION_RESUME));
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

    /** OFF while stopped or still starting. */
    static DecisionEngine.State state() {
        return state;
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

    static MicChooser.Choice micChoice() {
        return micChoice;
    }

    /** Takes effect the next time the mic opens. */
    static void setMicChoice(MicChooser.Choice newChoice) {
        micChoice = newChoice;
    }

    /** False means that music would come out of the phone's speaker. */
    static boolean isEarphonesConnected() {
        return earphonesConnected;
    }

    static void setListener(Listener newListener) {
        listener = newListener;
    }

    // ---- Service ----

    @Override
    public void onCreate() {
        super.onCreate();
        audioManager = getSystemService(AudioManager.class);
        music = MusicController.get(this);
        music.setOnTakenOver(this::onTakenOver);
        watcher = new MusicWatcher(this, mainHandler, this::onPlaybackChanged);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_START.equals(action)) {
            startListening();
        } else if (ACTION_STOP.equals(action)) {
            stopListening();
        } else if (ACTION_RESUME.equals(action)) {
            resumeMusic();
        } else if (ACTION_MARK.equals(action)) {
            mark(intent.getStringExtra(EXTRA_MARK));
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
        music.setOnTakenOver(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startListening() {
        createChannel();
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(state),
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
        earphonesConnected = earphonesInUse();
        watcher.start();
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler);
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
        watcher.stop();
        audioManager.unregisterAudioDeviceCallback(deviceCallback);
        mainHandler.removeCallbacks(pressPlayIfStillQuiet);
        synchronized (engineLock) {
            engineLock.notifyAll();
        }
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

    private void mark(String mark) {
        Listener current = listener;
        if (worker != null && current != null) {
            current.onMark(mark);
        }
    }

    // ---- Music, on the main thread ----

    /** The user tapped Resume music. */
    private void resumeMusic() {
        if (worker == null) {
            return;
        }
        synchronized (engineLock) {
            engine.onUserPlay();
            afterEngineChange();
        }
        mark(MARK_RESUME);
        // Some music apps do not start again by themselves after a long pause.
        mainHandler.removeCallbacks(pressPlayIfStillQuiet);
        mainHandler.postDelayed(pressPlayIfStillQuiet, RESUME_WAIT_MS);
    }

    private void pressPlayIfStillQuiet() {
        if (worker != null && !watcher.isPlaying() && earphonesInUse()) {
            music.pressPlay();
        }
    }

    /** Another app started playing for good, so the user pressed play. */
    private void onTakenOver() {
        synchronized (engineLock) {
            if (worker == null || engine.state() != DecisionEngine.State.PAUSED) {
                return;
            }
            engine.onUserPlay();
            afterEngineChange();
        }
        mark(MARK_USER_PLAY);
    }

    private void onPlaybackChanged() {
        synchronized (engineLock) {
            if (worker != null && engine.state() == DecisionEngine.State.WAITING) {
                updateWhileWaiting();
            }
        }
    }

    private boolean earphonesInUse() {
        return AudioOutput.isEarphones(AudioOutput.current(audioManager));
    }

    /** Call with engineLock held. Music on the speaker does not count as music. */
    private void updateWhileWaiting() {
        boolean connected = earphonesInUse();
        boolean changed = connected != earphonesConnected;
        earphonesConnected = connected;
        engine.setMusicPlaying(connected && watcher.isPlaying());
        afterEngineChange();
        if (changed && engine.state() == DecisionEngine.State.WAITING) {
            showNotification();
        }
    }

    /** Call with engineLock held, after anything that can change the state. */
    private void afterEngineChange() {
        DecisionEngine.State now = engine.state();
        if (now == state) {
            return;
        }
        state = now;
        applyToMusic(now);
        showNotification();
        engineLock.notifyAll();
    }

    private void showNotification() {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(state));
    }

    /** Safe on any thread. The changes happen in order on the main thread. */
    private void applyToMusic(DecisionEngine.State newState) {
        ModeConfig current = config;
        mainHandler.post(() -> music.apply(newState, current));
    }

    // ---- Mic thread ----

    private boolean isCurrentWorker() {
        return worker == Thread.currentThread();
    }

    private void listen() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        Listener current = listener;
        if (current != null) {
            current.onStarted();
        }
        activeConfig = config;
        startedAt = SystemClock.elapsedRealtime();
        longestGapMs = 0;
        try (SpeechDetector detector = new SpeechDetector(this, activeConfig.strictVad)) {
            synchronized (engineLock) {
                engine.setConfig(activeConfig);
                engine.setMusicPlaying(earphonesConnected && watcher.isPlaying());
                engine.start();
                afterEngineChange();
            }
            boolean newMusic = true;
            while (isCurrentWorker()) {
                if (!waitForMusic()) {
                    newMusic = true;
                    continue;
                }
                if (newMusic || devicesChanged) {
                    newMusic = false;
                    devicesChanged = false;
                    micChooser.reset(MicSource.hasEarphoneMic(audioManager), micChoice);
                }
                try (MicSource mic = MicSource.open(this, micChooser.mic())) {
                    listenWhileMusicPlays(mic, detector, current);
                } catch (IOException error) {
                    // Plugging and unplugging can break the mic for a moment.
                    if (++micFailures >= MIC_ATTEMPTS) {
                        throw error;
                    }
                    devicesChanged = true;
                    SystemClock.sleep(MIC_RETRY_MS);
                }
            }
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
                state = DecisionEngine.State.OFF;
                if (!earphonesInUse()) {
                    mainHandler.post(music::onEarphonesLost);
                }
                applyToMusic(DecisionEngine.State.OFF);
            }
            if (current != null) {
                current.onStopped();
            }
        }
    }

    /** The mic is closed here. Returns true when it should open. */
    private boolean waitForMusic() {
        synchronized (engineLock) {
            if (engine.state() != DecisionEngine.State.WAITING) {
                return true;
            }
            updateWhileWaiting();
            if (engine.state() != DecisionEngine.State.WAITING) {
                return true;
            }
            problem = "";
            try {
                // Woken early when playback changes. The timeout is for phones that do not say.
                if (isCurrentWorker()) {
                    engineLock.wait(WAIT_FOR_MUSIC_MS);
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    /** Returns when the music is over, the mic must change, or listening is stopped. */
    private void listenWhileMusicPlays(MicSource mic, SpeechDetector detector, Listener current)
            throws IOException {
        NoiseTracker noise = new NoiseTracker(activeConfig);
        // Earphone mics hear a little of the song, and that stops during a pause. So a
        // copy follows the quiet, and the original still knows the song afterwards.
        // Otherwise the singer would sound like a person when the music returns.
        NoiseTracker pausedNoise = null;
        short[] samples = new short[ModeConfig.FRAME_SAMPLES];
        long previousFrameAt = 0;
        boolean inCall = false;
        boolean playing = true;
        int lostChecks = 0;

        for (int count = 0; isCurrentWorker(); count++) {
            mic.read(samples);

            long now = SystemClock.elapsedRealtime();
            if (previousFrameAt != 0) {
                longestGapMs = Math.max(longestGapMs, now - previousFrameAt);
            }
            previousFrameAt = now;

            if (count % CHECK_EVERY_FRAMES == 0) {
                mic.checkRoute();
                if (count > 0) {
                    micFailures = 0;
                    if (micChooser.mic() == MicChooser.Mic.PHONE && !mic.isPhoneMic()) {
                        micChooser.phoneMicFailed();
                        return;
                    }
                }
                int audioMode = audioManager.getMode();
                inCall = audioMode != AudioManager.MODE_NORMAL
                        && audioMode != AudioManager.MODE_RINGTONE;
            }
            if (count % CHECK_MUSIC_EVERY_FRAMES == 0 || (devicesChanged && lostChecks == 0)) {
                playing = watcher.isPlaying();
                lostChecks = earphonesInUse() ? 0 : lostChecks + 1;
                if (lostChecks >= LOST_AFTER_CHECKS) {
                    onEarphonesLost();
                    return;
                }
            }
            if (lostChecks > 0) {
                // Decide nothing now, or the music could start on the speaker.
                continue;
            }
            if (devicesChanged) {
                return;
            }

            ModeConfig wanted = config;
            if (wanted != activeConfig) {
                detector.setStrict(wanted.strictVad);
                if (wanted.backgroundSeconds != activeConfig.backgroundSeconds
                        || wanted.backgroundPercentile != activeConfig.backgroundPercentile) {
                    noise = new NoiseTracker(wanted);
                    pausedNoise = null;
                }
                activeConfig = wanted;
                synchronized (engineLock) {
                    engine.setConfig(wanted);
                }
            }

            boolean silenced = mic.isSilenced();
            boolean suspended = inCall || silenced;
            float level = NoiseTracker.levelDb(samples);
            boolean speech = false;
            NoiseTracker background = pausedNoise != null ? pausedNoise : noise;
            if (!suspended) {
                background.add(level);
                speech = detector.isSpeech(samples);
            }

            Frame frame;
            boolean refused;
            synchronized (engineLock) {
                engine.setMusicPlaying(playing);
                engine.setSuspended(suspended);
                engine.onFrame(speech, level, background.backgroundDb(), background.isReady());
                afterEngineChange();
                refused = music.wasRefused();
                frame = new Frame(now - startedAt, activeConfig, mic.name(), level,
                        background.backgroundDb(), speech, engine, longestGapMs);
            }
            if (frame.state != DecisionEngine.State.PAUSED) {
                pausedNoise = null;
            } else if (pausedNoise == null) {
                pausedNoise = new NoiseTracker(noise);
            }

            problem = inCall ? "On hold: a call is active"
                    : silenced ? "On hold: another app is using the mic"
                    : refused ? "Android did not let HeyPause change the music" : "";
            latest = frame;
            if (current != null) {
                current.onFrame(frame);
            }
            if (frame.state == DecisionEngine.State.WAITING) {
                return;
            }
            if (frame.state == DecisionEngine.State.LISTENING && playing && noise.isReady()
                    && micChooser.onFrame(noise.backgroundDb(), activeConfig)) {
                return;
            }
        }
    }

    private void onEarphonesLost() {
        synchronized (engineLock) {
            earphonesConnected = false;
            // Before the state change, which would otherwise start the music again.
            mainHandler.post(music::onEarphonesLost);
            engine.onEarphonesLost();
            afterEngineChange();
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
                .addAction(0, getString(R.string.action_stop), pending(1, ACTION_STOP, null))
                .addAction(0, getString(R.string.action_resume), pending(2, ACTION_RESUME, null));

        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open != null) {
            builder.setContentIntent(PendingIntent.getActivity(this, 0, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }

        // Android shows three buttons at most, so test builds add the mark that fits now.
        if (BuildConfig.DEBUG) {
            if (state == DecisionEngine.State.DUCKED || state == DecisionEngine.State.PAUSED) {
                builder.addAction(0, getString(R.string.action_false_trigger),
                        pending(3, ACTION_MARK, MARK_FALSE_TRIGGER));
            } else {
                builder.addAction(0, getString(R.string.action_missed),
                        pending(4, ACTION_MARK, MARK_MISSED));
            }
        }
        return builder.build();
    }

    private static int textFor(DecisionEngine.State state) {
        switch (state) {
            case OFF:
                return R.string.state_off;
            case WAITING:
                return earphonesConnected ? R.string.state_waiting : R.string.state_no_earphones;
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
