package dev.sherry.xhide.feature

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import com.tencent.mm.ui.LauncherUI
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.toClassOrNull
import dev.sherry.xhide.R
import dev.sherry.xhide.core.Feature
import dev.sherry.xhide.core.Foreground
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Prefs
import dev.sherry.xhide.core.getTopMostActivity
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.core.showToast
import dev.sherry.xhide.host.Conversation
import dev.sherry.xhide.host.InputBar
import dev.sherry.xhide.core.hostClassLoader
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.sqrt

/**
 * The hidden-contacts state machine.
 *
 * Hiding is never a property of the list alone: a name counts as hidden only while the process is
 * in the away-hidden state, and never while the reveal override is on. Every surface hook asks this
 * object instead of reading the list itself, so the three states cannot drift apart.
 */
object HideContacts : Feature("隐藏联系人"), InputBar.Listener, InputBar.TalkerListener {

    private const val TAG = "HideContacts"

    private const val KEY_LIST = "hidden_contacts"

    const val DEFAULT_SHOW_COMMAND = "#show"
    const val DEFAULT_HIDE_COMMAND = "#hide"

    private const val CHATTING_UI_CLASS = "com.tencent.mm.ui.chatting.ChattingUI"
    private const val CHATTING_UI_PACKAGE = "com.tencent.mm.ui.chatting"

    var hiddenContacts: Set<String>
        get() = Prefs.getStringSet(KEY_LIST, emptySet())
        set(value) {
            val added = value - hiddenContacts
            if (added.isNotEmpty() && surfaceOn(HideSurface.MUTE)) {
                added.forEach { wxId ->
                    runCatching { Conversation.setDnd(wxId, true) }
                        .onFailure { Logger.e(TAG, "failed to mute newly hidden $wxId", it) }
                }
            }
            Prefs.putStringSet(KEY_LIST, value)
            Logger.i(TAG, "hidden list saved: ${value.size} entries")
            Conversation.reloadConversations()
        }

    /**
     * Deliberately memory-only: revealing is a gesture, a typed command or a schedule, and all three
     * mean "for this session". A process restart must come back hidden.
     */
    private var temporarilyShown = false

    /**
     * Deliberately persisted. Without this, someone picking up the phone and opening WeChat — or a
     * notification waking the process — would show the hidden list first and only hide it again on
     * the next departure, which is the opposite of the use case.
     */
    private var awayHidden by Prefs.prefOption("hide_away_hidden", false)

    val isHidingActive: Boolean get() = awayHidden && !temporarilyShown

    fun isHiddenNow(wxId: String): Boolean = isHidingActive && wxId in hiddenContacts

    /** The pass-through valve: while hiding is not in effect every rewriter skips its work. */
    val isShowingAll: Boolean get() = !isHidingActive

    var hideOnLeave by Prefs.prefOption("hide_on_leave", false)
    var hideOnLock by Prefs.prefOption("hide_on_lock", false)
    var gestureLongPressEnabled by Prefs.prefOption("hide_gesture_long_press", false)
    var gestureTripleTapEnabled by Prefs.prefOption("hide_gesture_triple_tap", false)
    var longPressMs by Prefs.prefOption("hide_long_press_ms", 500)
    var tripleTapMs by Prefs.prefOption("hide_triple_tap_ms", 500)
    var showCommand by Prefs.prefOption("hide_show_command", DEFAULT_SHOW_COMMAND)
    var hideCommand by Prefs.prefOption("hide_hide_command", DEFAULT_HIDE_COMMAND)
    var showHintText by Prefs.prefOption("hide_show_hint_text", "")
    var hideHintText by Prefs.prefOption("hide_hide_hint_text", "")

    /**
     * How long to wait after a pause before asking "did the user really leave" (ms). Below the gap
     * between WeChat's own page transitions the check misfires; above it the hide feels sluggish.
     */
    var awaySettleMs by Prefs.prefOption("hide_away_settle_ms", 350)

    val effectiveShowCommand: String get() = showCommand.trim().ifEmpty { DEFAULT_SHOW_COMMAND }

    val effectiveHideCommand: String get() = hideCommand.trim().ifEmpty { DEFAULT_HIDE_COMMAND }

    override fun install() {
        InputBar.addListener(this)
        InputBar.addTalkerListener(this)
        registerScreenOffReceiver()
        Foreground.ensureRegistered()
        Foreground.addOnChanged(foregroundListener)
        registerAwayWatchdog()
        installChatTracking()
        Logger.i(TAG, "hidden list has ${hiddenContacts.size} entries; hiding=${if (isHidingActive) "active" else "idle"}")
    }

    override fun uninstall() {
        InputBar.removeListener(this)
        InputBar.removeTalkerListener(this)
        Foreground.removeOnChanged(foregroundListener)
        unregisterAwayWatchdog()
        unregisterScreenOffReceiver()
        ShakeDetector.stop()
        super.uninstall()
        awayHidden = false
        temporarilyShown = false
    }

    fun setTemporarilyShown(shown: Boolean) {
        if (temporarilyShown == shown) return
        temporarilyShown = shown
        Conversation.reloadConversations()
    }

    private fun enterAwayHidden() {
        awayHidden = true
        finishHiddenChats()
        Conversation.reloadConversations()
    }

    // region triggers

    private val foregroundListener: (Boolean) -> Unit = { foreground ->
        // Leaving the foreground only ever hides; coming back never reveals — that is what the
        // gestures, the typed commands and the schedule are for.
        if (!foreground && hideOnLeave) enterAwayHidden()
    }

    private object ScreenOffReceiver : BroadcastReceiver() {

        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_OFF) return
            if (hideOnLock) enterAwayHidden()
            // Leaving hidden chats is this feature's own long-standing behaviour and is not gated
            // by the screen-off switch; it stays inert while the user is revealing on purpose.
            if (!temporarilyShown) finishHiddenChats()
        }
    }

    private var screenOffReceiverRegistered = false

    private fun registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return
        // Screen off is a protected broadcast, so runtime registration needs no exported flag.
        HostInfo.application.registerReceiver(ScreenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        screenOffReceiverRegistered = true
    }

    private fun unregisterScreenOffReceiver() {
        if (!screenOffReceiverRegistered) return
        screenOffReceiverRegistered = false
        runCatching { HostInfo.application.unregisterReceiver(ScreenOffReceiver) }
            .onFailure { Logger.w(TAG, "failed to unregister screen off receiver", it) }
    }

    private val awayHandler = Handler(Looper.getMainLooper())

    /**
     * The faster half of "left WeChat": the foreground tracker's started-count only reaches zero
     * after the leave animation finishes, so pressing Home would wait for onStop. Every pause
     * schedules a re-check; any page resuming first cancels it.
     *
     * The re-check must not use [Foreground.isForeground]: 350ms after Home the top page is paused
     * but not yet stopped, so the started-count still says "foreground" and would eat the trigger.
     */
    private val awayLifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {

        override fun onActivityPaused(activity: Activity) {
            if (!hideOnLeave) return
            awayHandler.removeCallbacks(awaySettleCheck)
            awayHandler.postDelayed(awaySettleCheck, awaySettleMs.toLong())
        }

        override fun onActivityResumed(activity: Activity) {
            awayHandler.removeCallbacks(awaySettleCheck)
            if (activity is LauncherUI) installTitleGestures(activity)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private val awaySettleCheck = Runnable {
        if (getTopMostActivity(allowPaused = false) != null) return@Runnable
        Logger.d(TAG, "away watchdog fired after ${awaySettleMs}ms settle")
        enterAwayHidden()
    }

    private var awayWatchdogRegistered = false

    private fun registerAwayWatchdog() {
        if (awayWatchdogRegistered) return
        HostInfo.application.registerActivityLifecycleCallbacks(awayLifecycleCallbacks)
        awayWatchdogRegistered = true
    }

    private fun unregisterAwayWatchdog() {
        if (!awayWatchdogRegistered) return
        awayWatchdogRegistered = false
        awayHandler.removeCallbacks(awaySettleCheck)
        runCatching { HostInfo.application.unregisterActivityLifecycleCallbacks(awayLifecycleCallbacks) }
            .onFailure { Logger.w(TAG, "failed to unregister away watchdog", it) }
    }

    /**
     * Both reveal gestures hang on the home-screen title, and they share one touch listener on
     * purpose: a single listener is the only way to tell "held long enough" apart from "first tap of
     * a triple tap". The click listener is a no-op that exists because a View only receives touch
     * events while clickable. Switches and thresholds are read inside the body, so changing them
     * applies from the next touch.
     */
    private fun installTitleGestures(activity: Activity) {
        val titleView = activity.window?.decorView?.findViewById<TextView>(android.R.id.text1)
        if (titleView == null) {
            Logger.w(TAG, "home-screen title not found; 长按/三击 gestures stay unavailable")
            return
        }
        if (!gesturedTitles.add(activity)) return

        var tapCount = 0
        var lastTapTime = 0L
        var downTime = 0L

        titleView.setOnClickListener { }
        titleView.setOnTouchListener { _, event ->
            // The listener outlives the feature: turning it off unhooks everything else but leaves
            // this view's listener in place, so it has to stay inert by itself.
            if (!isActive) return@setOnTouchListener false

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> downTime = event.eventTime

                MotionEvent.ACTION_UP -> {
                    val heldMs = event.eventTime - downTime
                    when {
                        heldMs >= longPressMs -> {
                            tapCount = 0
                            if (gestureLongPressEnabled) showTemporarily(activity)
                        }

                        !gestureTripleTapEnabled -> Unit

                        else -> {
                            tapCount = if (event.eventTime - lastTapTime > tripleTapMs) 1 else tapCount + 1
                            lastTapTime = event.eventTime
                            if (tapCount >= 3) {
                                tapCount = 0
                                showTemporarily(activity)
                            }
                        }
                    }
                }

                MotionEvent.ACTION_CANCEL -> tapCount = 0
            }
            false
        }
    }

    // Tracked per Activity rather than by a tag on the host's own title view.
    private val gesturedTitles = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())

    // endregion

    // region commands and hints

    override fun onTextChanged(footer: Any, text: String) {
        val typed = text.trim()
        val show = effectiveShowCommand
        val hide = effectiveHideCommand
        // If both commands are configured identically, dispatch on the current state: matching them
        // in source order would only ever hit one leg and the user could not switch back.
        val wantHide = typed == hide && (typed != show || temporarilyShown)
        when {
            wantHide -> reHide(footer)
            typed == show -> temporarilyShow(footer)
        }
    }

    private fun temporarilyShow(footer: Any) {
        val context = (footer as View).context
        InputBar.clearText(footer)
        if (temporarilyShown) {
            showToast(context, context.getString(R.string.contacts_hide_already_shown))
            return
        }
        temporarilyShown = true
        showToast(context, hintFor(context, showHintText, R.string.contacts_hide_shown_command_hint, effectiveHideCommand))
        Conversation.reloadConversations()
    }

    private fun reHide(footer: Any) {
        val context = (footer as View).context
        InputBar.clearText(footer)
        if (!temporarilyShown) {
            showToast(context, context.getString(R.string.contacts_hide_nothing_to_restore))
            return
        }
        temporarilyShown = false
        showToast(context, hintFor(context, hideHintText, R.string.contacts_hide_restored, effectiveShowCommand))
        Conversation.reloadConversations()
    }

    private fun showTemporarily(context: Context) {
        if (temporarilyShown) {
            showToast(context, context.getString(R.string.contacts_hide_already_shown))
            return
        }
        temporarilyShown = true
        showToast(context, hintFor(context, showHintText, R.string.contacts_hide_shown_command_hint, effectiveHideCommand))
        Conversation.reloadConversations()
    }

    /**
     * A blank custom hint means "use the built-in one", whose placeholder is filled with the *other*
     * command. Custom text is shown as written with only {command} substituted — never through
     * String.format, so a percent sign the user typed cannot crash the toast.
     */
    private fun hintFor(context: Context, custom: String, defaultRes: Int, command: String): String =
        if (custom.isBlank()) context.getString(defaultRes, command)
        else custom.replace("{command}", command)

    // endregion

    // region leaving hidden chats

    private val openChats: MutableSet<Activity> = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())

    private fun installChatTracking() {
        val chattingUi = CHATTING_UI_CLASS.toClassOrNull(hostClassLoader) ?: return
        chattingUi.reflekt().firstMethodOrNull { name = "onCreate"; parameterCount = 1 }?.let { method ->
            track(method.self.hookAfter { openChats += thisObject as Activity })
        }
        chattingUi.reflekt().firstMethodOrNull { name = "onDestroy"; parameterCount = 0 }?.let { method ->
            track(method.self.hookAfter { openChats -= thisObject as Activity })
        }
    }

    /**
     * As of 8.0.76 a chat is usually a fragment inside LauncherUI, not an Activity, so finishing the
     * Activity would do nothing. The fragment is closed through WeChat's own MMFragment.finish(),
     * which pops the back stack onto the conversation list.
     *
     * `setUserName` never clears the talker when leaving a chat, so the current fragment has to be
     * confirmed as a chat page before the talker is trusted — otherwise this would eject the user
     * from an unrelated screen. Nothing here uses startActivity: background activity starts are
     * restricted since Android 10 and would be silently dropped at exactly the moment the screen
     * goes off.
     */
    private fun finishHiddenChats() {
        val talker = InputBar.currentTalker
        val hiddenTalker = talker.isNotEmpty() && talker in hiddenContacts
        val launcher = LauncherUI.getInstance()
        val fragment = launcher?.reflekt()
            ?.firstMethodOrNull { name = "getCurrentFragmet"; parameterCount = 0 }
            ?.invoke()
        val fragmentClass = fragment?.javaClass?.name.orEmpty()

        Logger.d(TAG, "close hidden chats: hiddenTalker=$hiddenTalker fragment=$fragmentClass activityChats=${openChats.size}")

        if (hiddenTalker && fragmentClass.startsWith(CHATTING_UI_PACKAGE)) {
            fragment?.reflekt()?.firstMethodOrNull { name = "finish"; parameterCount = 0 }?.invoke()
        }

        // Snapshot first: finish() makes WeChat run onDestroy, which mutates the set we would be
        // iterating.
        openChats.toList().forEach { activity ->
            val wxId = activity.intent.getStringExtra("Chat_User") ?: return@forEach
            if (wxId !in hiddenContacts) return@forEach
            Logger.d(TAG, "finishing hidden ChattingUI activity")
            activity.finish()
        }
    }

    override fun onTalkerChanged(talker: String) {
        if (isHidingActive && talker in hiddenContacts) {
            ShakeDetector.start(HostInfo.application)
        } else {
            ShakeDetector.stop()
        }
    }

    /**
     * Shaking inside a hidden chat leaves the chat. It is not a hide trigger and has no switch: it
     * runs only while a hidden chat is open, because being seen mid-conversation is the emergency
     * this covers.
     */
    private object ShakeDetector : SensorEventListener {

        private const val SHAKE_THRESHOLD = 4.5f

        private var sensorManager: SensorManager? = null
        private var lastShakeTime = 0L

        fun start(context: Context) {
            if (sensorManager != null) return
            sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            sensorManager?.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)
        }

        fun stop() {
            sensorManager?.unregisterListener(this)
            sensorManager = null
        }

        override fun onSensorChanged(event: SensorEvent?) {
            if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return

            val values = event.values
            val gForce = sqrt(
                (values[0] * values[0] + values[1] * values[1] + values[2] * values[2]).toDouble()
            ).toFloat() / SensorManager.GRAVITY_EARTH

            if (gForce <= SHAKE_THRESHOLD) return

            val now = System.currentTimeMillis()
            if (lastShakeTime + 1000 > now) return
            lastShakeTime = now

            Logger.d(TAG, "shake detected, leaving conversation page")
            val intent = Intent(HostInfo.application, LauncherUI::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            HostInfo.application.startActivity(intent)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    // endregion
}
