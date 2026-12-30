package com.bnt.heypause;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/** Debug builds only. Shows a saved crash on the next launch and sets up the test log. */
public class DebugApp extends Application implements Application.ActivityLifecycleCallbacks {

    private boolean checkedForCrash;

    @Override
    public void onCreate() {
        super.onCreate();

        Thread.UncaughtExceptionHandler systemHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                CrashStore.save(this, thread, error);
            } catch (Throwable saveError) {
                Log.e("DebugApp", "Could not save the crash", saveError);
            } finally {
                // Let Android close the app as usual.
                if (systemHandler != null) {
                    systemHandler.uncaughtException(thread, error);
                }
            }
        });

        registerActivityLifecycleCallbacks(this);
        ListenService.setListener(new TestLogger(this));
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
        // The crash screen runs in its own process, which also creates a DebugApp.
        if (checkedForCrash || activity instanceof CrashActivity) {
            return;
        }
        checkedForCrash = true;
        if (CrashStore.exists(this)) {
            activity.startActivity(new Intent(activity, CrashActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    @Override
    public void onActivityStarted(Activity activity) {
    }

    @Override
    public void onActivityResumed(Activity activity) {
    }

    @Override
    public void onActivityPaused(Activity activity) {
    }

    @Override
    public void onActivityStopped(Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
    }
}
