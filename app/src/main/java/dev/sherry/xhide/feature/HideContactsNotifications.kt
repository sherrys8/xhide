package dev.sherry.xhide.feature

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.sherry.xhide.R
import dev.sherry.xhide.core.Feature
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.ProcessKind
import dev.sherry.xhide.core.dexMethod
import dev.sherry.xhide.core.hookBefore

/**
 * Notification suppression for 隐藏联系人, split out of [HideContacts] so it can also load in
 * `com.tencent.mm:push`.
 *
 * ## Why this is a separate feature
 *
 * WeChat raises new-message notifications from `com.tencent.mm.booter.CoreService`, which the host
 * manifest pins to `android:process=":push"`. [HideContacts] only loads in the main process — which
 * means a `dealNotify` hook installed there would be registered in a process that never calls it.
 * The suppression therefore (almost) never fired. There is a second path on top of that: the
 * LightPush builder raises the notification and plays the ringtone/vibration straight off the push
 * payload and never goes through `dealNotify` at all, so it was not covered even in principle.
 *
 * Widening [HideContacts]'s process set is not an option: its install is almost entirely
 * main-process work (SQL hooks, LauncherUI/ChattingUI hooks, the screen-off receiver, the shake
 * detector) that would be wrong — and in parts racy — if it ran a second time in `:push`. So only
 * the two notification hooks live here, in a feature that opts into main + push.
 *
 * ## Not user-visible on purpose
 *
 * This feature is always enabled (defaultEnabled = true): notification suppression is not a separate
 * user-facing concept — it is part of "隐藏联系人" — and a second toggle for the same concept would
 * only be confusing. Instead the hooks are installed unconditionally and read the persisted on/off
 * state per invocation, so flipping the 隐藏联系人 switch takes effect immediately without a restart,
 * in both processes.
 *
 * ## 显示态透传
 *
 * 拦截的前提是「当前真的处于隐藏态」（[HideContacts.awayHiddenNow]，落盘、`:push` 可读）。
 * 到点恢复显示、或本身就没进隐藏态时，宿主通知原样弹出，联系人是谁就显示谁；此时不会出现
 * 「明明能看到会话，却收到一条微信团队」的错位。
 *
 * 「微信团队提醒」面自己就带拦截：只要它开着，隐藏态下原通知被替换成团队提醒，不再需要同时
 * 打开「消息通知」。反之「消息通知」只做静默抑制，不开团队提醒就不会补任何提示。
 *
 * ## Known inconsistency: `temporarilyShown` is main-process only
 *
 * [HideContacts]'s temporary-show escape hatch (`#show` in the input bar, or the triple-tap on the
 * main-screen title) is a plain in-memory flag in the main process; it is deliberately **not**
 * persisted. `:push` cannot see it, and duplicating it into MMKV would mean persisting a state that
 * is supposed to die with the process. The accepted consequence: while temporary-show is active a
 * hidden contact's chats and contact rows reappear, but their **notifications stay suppressed**
 * (`awayHidden` is still true). Use 定时到点恢复显示 or 关掉隐藏联系人 if notifications must come back.
 */
object HideContactsNotifications : Feature("隐藏联系人通知抑制", setOf(ProcessKind.MAIN, ProcessKind.PUSH)) {

    private const val TAG = "HideContactsNotifications"

    override val defaultEnabled: Boolean get() = true

    /**
     * `com.tencent.mm.booter.notification.x.d(x self, String talker, String content, int msgType,
     * int tipsFlag, boolean isRevokeMessage)` — `static void`, so `args[1]` is the talker and
     * cancelling means `result = null`.
     *
     * Verified identical on both trees:
     * - 8.0.76 `com/tencent/mm/booter/notification/x.java:231`, anchor string at `:249`
     * - 8.0.69 `com/tencent/mm/booter/notification/x.java:319`, anchor string at `:394`
     *
     * The anchor occurs exactly once in each tree.
     */
    private val methodDealNotify by dexMethod {
        searchPackages("com.tencent.mm.booter.notification")
        matcher {
            paramCount(6)
            usingEqStrings("jacks dealNotify, talker:%s, msgtype:%d, tipsFlag:%d, isRevokeMesasge:%B content:%s")
        }
    }

    /**
     * `com.tencent.mm.booter.notification.e0.f(long msgId, String userName, String nickName,
     * String content, String avatarPath, Map msgSource, j4 cmd)` — the LightPush notification
     * builder, an **instance** method returning `void`, so cancelling is `result = null`.
     *
     * `args[1]` is the userName: the guard `if (t8.K0(str) || t8.K0(str2))` logs
     * `"LightPush [NO NOTIFICATION] Util.isNullOrNil(userName) || Util.isNullOrNil(nickName)"`
     * (8.0.76 `:497`), binding `str`→userName positionally, and `str` is reused as the talker
     * further down (`"... talker: %s, tipsFlag: %s "`).
     *
     * `allowFailure` covers **only the 0-hit case**: only 8.0.76 and 8.0.69 could be inspected, and
     * on an unverified 8.0.6x build a 0-hit must degrade to "LightPush notifications stay visible"
     * rather than marking the whole feature broken.
     */
    private val methodNotifyForLightPush by dexMethod(allowFailure = true) {
        searchPackages("com.tencent.mm.booter.notification")
        matcher {
            paramCount(7)
            usingEqStrings("notifyForLightPush push:isShake: %B, isSound: %B ctrlFlag:%s")
        }
    }

    /**
     * 这条消息是否处在「该由我们接管通知」的条件下：总开关开着、人在名单里、**并且当前是隐藏态**。
     *
     * 隐藏态用 [HideContacts.awayHiddenNow]（落盘的那一位）而不是 `isHidingActive`：通知在
     * `:push` 里发，那边没有主进程的 `temporarilyShown`，看内存态只会拿到独立的初值。
     *
     * 这一层判断是显示态透传的关键：列表已经可见的时候再去拦通知、发团队提醒，用户看到的就是
     * 「明明没隐藏却收到微信团队」——这正是要修掉的行为。
     */
    private fun isCandidate(wxId: String): Boolean =
        HideContacts.isEnabled &&
                HideContacts.awayHiddenNow &&
                wxId in HideContacts.hiddenContacts

    /**
     * 是否要拦掉宿主这条通知。
     *
     * 两个面都能让通知消失：`TEAM_SUMMARY` 是"换成微信团队"，`NOTIFICATIONS` 是"静默吞掉"。
     * 只要开了其中一个就拦，再由 [shouldReplace] 决定要不要补一条团队提醒。
     */
    private fun isSuppressed(wxId: String): Boolean =
        isCandidate(wxId) &&
                (surfaceOn(HideSurface.TEAM_SUMMARY) || surfaceOn(HideSurface.NOTIFICATIONS))

    /** 拦掉之后要不要补「微信团队」提醒：只有开了这一面才补，否则就是无声抑制。 */
    private fun shouldReplace(wxId: String): Boolean =
        isCandidate(wxId) && surfaceOn(HideSurface.TEAM_SUMMARY)

    // ── 微信团队提醒 ────────────────────────────────────────────────────────────────────────────
    //
    // Suppressing a notification leaves the user with no trace at all, so this surface posts a
    // replacement alert of our own whose tap target is WeChat's 微信团队 chat.
    //
    // It deliberately does NOT write anything into that conversation: a locally inserted message
    // cannot raise WeChat's notification (WeChat builds notifications on its own receive path, not on
    // a storage write), and the message-storage API is not initialised in `:push` anyway. A plain
    // notification needs neither, which is what lets this run where the suppression already happens.
    //
    // The channel has to be created by us — on API 26+ a notification carrying an unknown channel id
    // is dropped silently. It is named after xhide rather than after 微信团队 on purpose: channels are
    // listed under the hosting app, and borrowing the real channel name would make our alert look
    // like one the user can mute through WeChat's own settings.

    private const val CHANNEL_ALERT = "xhide_hidden_alert"
    private const val ALERT_NOTIFICATION_ID = 0x5AC6
    private const val CHATTING_UI = "com.tencent.mm.ui.chatting.ChattingUI"
    private const val WEIXIN_TALKER = "weixin"

    /** Called from inside both suppression bodies, strictly after the host notification was cancelled. */
    private fun postTeamAlert() {
        if (!surfaceOn(HideSurface.TEAM_SUMMARY)) return

        val context = HostInfo.application
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureAlertChannel(manager)

        // 微信团队 is just another talker, so tapping lands inside that conversation instead of the
        // home list.
        val openTeamChat = Intent().apply {
            setClassName(context.packageName, CHATTING_UI)
            putExtra("Chat_User", WEIXIN_TALKER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val notification = Notification.Builder(context, CHANNEL_ALERT)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(context.getString(R.string.contacts_hide_alert_title))
            .setContentText(context.getString(R.string.contacts_hide_alert_body))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    ALERT_NOTIFICATION_ID,
                    openTeamChat,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .build()

        // A stable id: repeated arrivals refresh this one alert instead of stacking a copy per message.
        manager.notify(ALERT_NOTIFICATION_ID, notification)
        Logger.d(TAG, "posted the 微信团队 alert for a suppressed message")
    }

    private fun ensureAlertChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ALERT) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERT,
                HostInfo.application.getString(R.string.contacts_hide_alert_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
    }

    override fun install() {
        // Both bodies only cancel the call; they mutate no WeChat state and so cannot re-trigger the
        // method they are hooked onto.
        //
        // Accepted design: as an always-enabled feature both hooks are installed even when
        // 隐藏联系人 itself is off — the on/off decision is made *per invocation*, inside the bodies,
        // by isSuppressed(). That is what buys restart-free toggling of the 隐藏联系人 switch in
        // both processes (and in :push, where none of HideContacts' runtime state exists). The price
        // is two permanently installed hooks that do nothing but an MMKV read and an early return
        // while the feature is off. Deliberate.
        if (methodDealNotify.isResolved) {
            track(methodDealNotify.method.hookBefore(priority = 100) {
                val talker = args[1] as? String ?: return@hookBefore
                if (!isSuppressed(talker)) return@hookBefore
                Logger.i(TAG, "suppressing message notification from $talker")
                result = null
                if (shouldReplace(talker)) postTeamAlert()
            })
        } else {
            Logger.w(TAG, "dealNotify wasn't resolved; message notifications stay visible")
        }

        if (!methodNotifyForLightPush.isResolved) {
            Logger.w(TAG, "LightPush notify method not resolved; its notifications stay visible")
            return
        }

        track(methodNotifyForLightPush.method.hookBefore(priority = 100) {
            val userName = args[1] as? String ?: return@hookBefore
            if (!isSuppressed(userName)) return@hookBefore
            Logger.i(TAG, "suppressing LightPush notification from $userName")
            result = null
            if (shouldReplace(userName)) postTeamAlert()
        })
    }
}
