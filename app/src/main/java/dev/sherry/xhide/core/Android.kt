@file:SuppressLint("DiscouragedPrivateApi", "PrivateApi")

package dev.sherry.xhide.core

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityThread
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.IBinder
import android.util.ArrayMap
import android.widget.Toast
import dev.sherrys8.reflekt.utils.makeAccessible

private val mActivitiesField by lazy {
    ActivityThread::class.java.getDeclaredField("mActivities").makeAccessible()
}

private val pausedField by lazy {
    ActivityThread.ActivityClientRecord::class.java.getDeclaredField("paused").makeAccessible()
}

private val activityField by lazy {
    ActivityThread.ActivityClientRecord::class.java.getDeclaredField("activity").makeAccessible()
}

/**
 * Walks the process's own activity table. [allowPaused] matters for the "did the user really leave"
 * re-check: right after Home the top activity is paused but not yet stopped, so a started-count
 * based check would still claim WeChat is in the foreground.
 */
fun getTopMostActivity(allowPaused: Boolean = false): Activity? = runCatching {
    val thread = ActivityThread.currentActivityThread()

    @Suppress("UNCHECKED_CAST")
    val records = mActivitiesField.get(thread) as ArrayMap<IBinder, ActivityThread.ActivityClientRecord>

    records.values
        .filter { record -> allowPaused || pausedField.get(record) == false }
        .mapNotNull { record -> activityField.get(record) as? Activity }
        .lastOrNull()
}.getOrElse {
    Logger.e("Activities", "failed to get top-most activity", it)
    null
}

val Activity.currentWxId: String?
    get() = intent.getStringExtra("Contact_User")
        ?: intent.getStringExtra("RoomInfo_Id")
        ?: intent.getStringExtra("room_name")
        ?: intent.getStringExtra("Contact_ChatRoomId")
        ?: intent.getStringExtra("Chat_User")

fun showToast(context: Context, content: String) = Toast.makeText(context, content, Toast.LENGTH_SHORT).show()

inline val Context.isDarkMode: Boolean
    get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

inline fun <reified T : Any> Context.getSystemService(): T = getSystemService(T::class.java)!!

val Context.baseActivity: Activity?
    get() {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
