package dev.sherry.xhide.core

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Process-wide foreground tracking for the host, built on ActivityLifecycleCallbacks — there is no
 * other global signal. Foreground means at least one host activity is between onStart and onStop;
 * the started count is the orientation-change-safe way to see that.
 */
object Foreground {

    @Volatile
    var isForeground = false
        private set

    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    private var startedCount = 0
    private var registered = false

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedCount++
            if (startedCount == 1) update(true)
        }

        override fun onActivityStopped(activity: Activity) {
            startedCount = (startedCount - 1).coerceAtLeast(0)
            if (startedCount == 0) update(false)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityResumed(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    fun ensureRegistered() {
        if (registered) return
        registered = true
        // Seed from the live activity stack so we do not start out wrongly "background".
        isForeground = getTopMostActivity(allowPaused = false) != null
        if (isForeground) startedCount = 1
        HostInfo.application.registerActivityLifecycleCallbacks(callbacks)
    }

    /**
     * Listeners never fire for the current state, so read [isForeground] when you need it. Re-adding
     * the same instance keeps one subscription, which is what lets a feature call this on every
     * activity create.
     */
    fun addOnChanged(listener: (Boolean) -> Unit) {
        listeners -= listener
        listeners += listener
    }

    fun removeOnChanged(listener: (Boolean) -> Unit) {
        listeners -= listener
    }

    private fun update(foreground: Boolean) {
        if (isForeground == foreground) return
        isForeground = foreground
        listeners.forEach { it(foreground) }
    }
}
