package com.github.catvod;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;

import java.lang.ref.WeakReference;

/**
 * v3.26: base Init only stored the Application context
 * (App.attachBaseContext -> Init.set). Shells whose spiders
 * pop config/QR dialogs also expose the foreground activity
 * through Init.getActivity()/setActivity(); without that
 * channel a spider that looks here finds no activity and
 * reports "当前壳子无法弹窗". Keep the original set/context
 * API byte-compatible, add activity registration plus
 * lifecycle tracking so the foreground activity is always
 * available whichever channel a spider checks.
 */
public class Init {

    private static WeakReference<Context> contextRef;
    private static WeakReference<Activity> activityRef;
    private static boolean tracking;

    public static void set(Context context) {
        contextRef = new WeakReference<>(context);
        if (context instanceof Activity)
            activityRef = new WeakReference<>(
                    (Activity) context);
        Context app = context == null ? null
                : context.getApplicationContext();
        if (app instanceof Application && !tracking) {
            tracking = true;
            ((Application) app)
                    .registerActivityLifecycleCallbacks(
                    new Application
                            .ActivityLifecycleCallbacks() {
                        @Override public void
                                onActivityResumed(
                                        Activity a) {
                            activityRef =
                                    new WeakReference<>(a);
                        }
                        @Override public void
                                onActivityPaused(
                                        Activity a) {
                            Activity cur = getActivity();
                            if (cur == a)
                                activityRef = null;
                        }
                        @Override public void
                                onActivityCreated(
                                        Activity a,
                                        Bundle b) {}
                        @Override public void
                                onActivityStarted(
                                        Activity a) {}
                        @Override public void
                                onActivityStopped(
                                        Activity a) {}
                        @Override public void
                                onActivitySaveInstanceState(
                                        Activity a,
                                        Bundle b) {}
                        @Override public void
                                onActivityDestroyed(
                                        Activity a) {
                            Activity cur = getActivity();
                            if (cur == a)
                                activityRef = null;
                        }
                    });
        }
    }

    public static Context context() {
        return contextRef == null ? null : contextRef.get();
    }

    public static void setActivity(Activity activity) {
        activityRef = activity == null ? null
                : new WeakReference<>(activity);
    }

    public static Activity getActivity() {
        return activityRef == null ? null
                : activityRef.get();
    }
}
