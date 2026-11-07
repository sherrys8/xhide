package android.app;

import android.os.IBinder;

import java.util.Map;

/**
 * CompileOnly shape of the hidden platform class. Only the members the module names at compile
 * time are declared; everything else is reached reflectively at runtime.
 */
public class ActivityThread {

    public Map<IBinder, ActivityClientRecord> mActivities;

    public static ActivityThread currentActivityThread() {
        throw new RuntimeException("Stub!");
    }

    public static class ActivityClientRecord {

        public boolean paused;

        public Activity activity;
    }
}
