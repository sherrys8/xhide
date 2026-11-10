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
import android.view.ViewParent
import android.view.ViewGroup
import android.widget.TextView
import com.tencent.mm.ui.LauncherUI
import dev.sherrys8.reflekt.reflekt
import dev.sherrys8.reflekt.utils.toClassOrNull
import dev.sherry.xhide.R
import dev.sherry.xhide.core.Feature
import dev.sherry.xhide.core.Foreground
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Prefs
import dev.sherry.xhide.core.dexClass
import dev.sherry.xhide.core.dexConstructor
import dev.sherry.xhide.core.dexMethod
import dev.sherry.xhide.core.getTopMostActivity
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.core.hookBefore
import dev.sherry.xhide.core.showToast
import dev.sherry.xhide.host.Conversation
import dev.sherry.xhide.host.Database
import dev.sherry.xhide.host.InputBar
import dev.sherry.xhide.core.hostClassLoader
import org.luckypray.dexkit.query.enums.MatchType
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
object HideContacts : Feature("隐藏联系人"), InputBar.Listener, InputBar.TalkerListener, Database.InsertListener {

    private const val TAG = "HideContacts"

    private const val KEY_LIST = "hidden_contacts"

    /** [temporarilyShown] 给 `:push` 看的镜像，见那个属性的注释。 */
    private const val KEY_TEMPORARILY_SHOWN = "hide_temporarily_shown"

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
     * 本会话临时显示。内存是权威值，同时镜像一份进 MMKV。
     *
     * 镜像不是为了让重启后仍显示——`install()` 会把它归零，语义仍是一个会话。镜像唯一的用途是
     * 让 `:push` 读得到：通知在那个进程发出，它拿不到这里的内存位，看不到就会把「用户正看着」的
     * 状态当成隐藏，照样拦通知、换成「微信团队」。
     */
    private var temporarilyShownMemory = false

    private var temporarilyShown: Boolean
        get() = temporarilyShownMemory
        set(value) {
            if (temporarilyShownMemory == value) return
            temporarilyShownMemory = value
            Prefs.putBool(KEY_TEMPORARILY_SHOWN, value)
        }

    /**
     * Deliberately persisted. Without this, someone picking up the phone and opening WeChat — or a
     * notification waking the process — would show the hidden list first and only hide it again on
     * the next departure, which is the opposite of the use case.
     */
    private var awayHidden by Prefs.prefOption("hide_away_hidden", false)

    /**
     * 定时「恢复显示」的持久锁。落盘而不是内存：用户排的是「这段时间要能看到」，
     * 离开微信、息屏、进程重启都不该把它打断，否则下一次切后台就会把显示窗口吃掉。
     * 只有「到点隐藏」或者用户手动 #hide 才关掉它。
     */
    private var scheduleShown by Prefs.prefOption("hide_schedule_shown", false)

    val isHidingActive: Boolean get() = awayHidden && !temporarilyShown

    /**
     * 只包含落盘的那一层隐藏态，跨进程可读。
     *
     * [isHidingActive] 还叠了主进程内存里的 [temporarilyShown]，而通知是在 `:push` 里发的，
     * 那边看到的内存位永远是初始值。通知侧要判断「现在到底是隐藏还是显示」，只能认这一层。
     */
    val awayHiddenNow: Boolean get() = awayHidden

    /**
     * [temporarilyShown] 的跨进程镜像。通知侧用它判断「用户此刻是不是正临时看着列表」。
     *
     * 读的是落盘值而不是属性本身：`:push` 里那份内存位是独立初始化的 false，直接读属性会永远
     * 得到「没在显示」。
     */
    val temporarilyShownNow: Boolean get() = Prefs.getBool(KEY_TEMPORARILY_SHOWN, false)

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
     * Auto-reject a hidden contact's call instead of only silencing it. Gate for the reject legs in
     * the Voip installers; without the 通话 surface they do nothing at all.
     */
    var autoRejectVoip by Prefs.prefOption("hide_auto_reject", false)

    val autoRejectVoipEnabled: Boolean get() = autoRejectVoip

    /**
     * How long to wait after a pause before asking "did the user really leave" (ms). Below the gap
     * between WeChat's own page transitions the check misfires; above it the hide feels sluggish.
     */
    var awaySettleMs by Prefs.prefOption("hide_away_settle_ms", 350)

    val effectiveShowCommand: String get() = showCommand.trim().ifEmpty { DEFAULT_SHOW_COMMAND }

    val effectiveHideCommand: String get() = hideCommand.trim().ifEmpty { DEFAULT_HIDE_COMMAND }

    override fun install() {
        // 上一个会话可能被系统直接杀掉，没走到 uninstall；镜像残留 true 会让 :push 以为用户还在
        // 看列表，于是放行通知、联系人名字直接露在锁屏上。新进程即新会话，先归零。
        temporarilyShownMemory = false
        Prefs.putBool(KEY_TEMPORARILY_SHOWN, false)
        installSqlHooks()
        hookNewMessageNotification()
        hookPatMessage()
        installListHooks()
        installSearchHooks()
        installMomentsHooks()
        installExtraSurfaceHooks()
        installVoipHooks()
        installBlockHooks()
        installProfileHooks()
        installHomeDot()
        installSchedules()
        Database.addQueryListener(queryListener)
        Database.addInsertListener(this)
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
        uninstallSchedules()
        Database.removeQueryListener(queryListener)
        Database.removeInsertListener(this)
        clearHomeDot()
        uninstallHomeDot()
        InputBar.removeListener(this)
        InputBar.removeTalkerListener(this)
        Foreground.removeOnChanged(foregroundListener)
        unregisterAwayWatchdog()
        unregisterScreenOffReceiver()
        ShakeDetector.stop()
        super.uninstall()
        awayHidden = false
        // 直接写字段和落盘值，不走 setter：内存若已是 false，setter 会早退，残留的镜像就清不掉。
        temporarilyShownMemory = false
        Prefs.putBool(KEY_TEMPORARILY_SHOWN, false)
    }

    private val queryListener = Database.QueryListener { sql ->
        rewriteMomentsFeedSql(sql) ?: rewriteMomentsCommentsSql(sql) ?: rewriteFtsSql(sql)
    }

    /**
     * 「收到隐藏联系人的消息」这件事的准确信号：消息入库。用它而不是会话变更事件，是因为后者在置顶、
     * 未读变化时也会派发，会把没有新消息的联系人也记进标题栏红点的待看名单。
     */
    override fun onInsert(table: String, values: android.content.ContentValues) {
        if (table != "message") return
        onHiddenMessageArrived(values)
    }

    // 这里原本有个 setTemporarilyShown(shown) 方便外部改临时显示；属性改成自定义 setter 之后，
    // 它和属性 setter 生成同一个 JVM 签名 (Z)V，编译期平台声明冲突。调用方（定时）已改走
    // applyScheduleAction，外部也不再需要这个入口，所以直接移除而不是改名。

    /**
     * Applies a schedule firing as a *persistent* state flip rather than a session-only reveal.
     *
     * [hide] = true  -> 进入隐藏态并关掉显示锁，之后离开微信仍是隐藏。
     * [hide] = false -> 放开隐藏态并打开显示锁，离开微信/息屏都不再触发隐藏，
     *                   直到下一次「到点隐藏」或用户手动 #hide。
     */
    fun applyScheduleAction(hide: Boolean) {
        if (hide) {
            scheduleShown = false
            val wasHidden = awayHidden
            val wasShown = temporarilyShown
            temporarilyShown = false
            awayHidden = true
            // 和 enterAwayHidden 同一条判据：状态位没翻但覆盖还开着时，列表也要重绘。
            if (!wasHidden || wasShown) Conversation.reloadConversations()
            finishHiddenChats()
        } else {
            scheduleShown = true
            temporarilyShown = false
            val wasHidden = awayHidden
            awayHidden = false
            if (wasHidden) Conversation.reloadConversations()
        }
    }

    /** Drops the display lock without touching the hide state — used when the last schedule is deleted. */
    fun clearScheduleShown() {
        scheduleShown = false
    }

    private fun enterAwayHidden() {
        // 定时显示窗口内离开微信/息屏不算「离开」：用户明确要求这段时间保持可见。
        if (scheduleShown) {
            Logger.d(TAG, "away trigger ignored: schedule keeps the list shown")
            return
        }
        val wasHidden = awayHidden
        val wasShown = temporarilyShown
        temporarilyShown = false
        awayHidden = true
        // 已经处于隐藏态但覆盖还开着时也要重绘：状态位没翻，可列表此刻正显示着覆盖前的内容。
        if (!wasHidden || wasShown) Conversation.reloadConversations()
        finishHiddenChats()
    }

    // region row-level event suppression and pat messages

    /**
     * Re-entrancy guard for [hookNewMessageNotification].
     *
     * `markAsRead` mutates the conversation via `ConversationStorage.updateUnreadByTalker`, and that
     * mutation makes the storage fire *this very notification again* for the same talker. Without a
     * guard the hook body re-enters itself with every condition still satisfied, recursing until the
     * thread's 4 MB stack is exhausted — which killed WeChat on startup (SIGSEGV in the guard page,
     * surfacing inside xlog's printf because ART only inserts stack-overflow checks in Java frames,
     * not in JNI) whenever a hidden contact had unread messages waiting to sync.
     *
     * Thread-local because WeChat dispatches this notification synchronously on the calling thread.
     */
    private val markingAsRead = ThreadLocal.withInitial { false }

    /**
     * 隐藏联系人收到新消息时的两处处置，都挂在同一个宿主事件上（`ConversationStorage` 的通知派发，
     * type 3；微信在每条新消息、置顶、未读变化之后同步派发一次）。两件事分属两个面：
     *
     * - **摘掉事件**，闸 [HideSurface.CONVERSATIONS]。不摘的话适配器在任何 SQL 查询之前就看见这一行，
     *   查询改写白做；在源头取消没有竞态问题 —— 隐藏联系人根本到不了适配器。
     * - **清掉未读**，闸 [HideSurface.UNREAD]。`updateUnreadByTalker` 会把该会话未读归零并把消息标成
     *   已读，这是**往真库里写、且不可逆**：被清掉的那条消息，之后即使恢复显示也没有任何「未读」痕迹。
     *   所以它只由「未读角标」那一面承诺（它的文案写的就是「计算未读数时不计入」），不再跟着「隐藏会话
     *   列表」默认发生 —— 用户 2026-11-06 定：收到隐藏联系人的消息时，那条消息要留着。
     *
     * type 5（全局重载）不摘：那是 [Conversation.reloadConversations] 用来触发全量重查的通路；
     * 空 talker 检查顺带挡掉它用的 `""` 哨兵。
     */
    private fun hookNewMessageNotification() {
        val method = Conversation.methodNotifyConversationChanged
        if (!method.isResolved) {
            Logger.w(TAG, "conversation notify method not resolved; new-message suppression unavailable")
            return
        }

        track(method.method.hookBefore {
            val eventType = args[0] as? Int ?: return@hookBefore
            if (eventType != 3) return@hookBefore
            if (temporarilyShown) return@hookBefore
            // 两处处置分属两个面，见函数注释：摘事件跟着「隐藏会话列表」，写库清未读跟着「未读角标」。
            val rowsHidden = surfaceOn(HideSurface.CONVERSATIONS)
            val unreadSuppressed = surfaceOn(HideSurface.UNREAD)
            if (!rowsHidden && !unreadSuppressed) return@hookBefore
            val talker = args[2] as? String ?: return@hookBefore
            if (talker.isEmpty()) return@hookBefore
            if (talker !in hiddenContacts) return@hookBefore

            // Already inside our own markAsRead: this is the storage echoing our write back at us.
            // Still cancel the event so the row never reaches an adapter, but do not write again.
            if (markingAsRead.get() == true) {
                if (rowsHidden) result = null
                return@hookBefore
            }

            if (unreadSuppressed) {
                markingAsRead.set(true)
                try {
                    Conversation.markAsRead(talker)
                } finally {
                    markingAsRead.set(false)
                }
            }
            if (rowsHidden) result = null
        })
    }

    /**
     * Suppresses 拍一拍 ("… 拍了拍 …") from a hidden contact.
     *
     * `PatMsgExtension.insertPatMsg` is the single writer of the pat system message: it either
     * creates a new `922746929` row or merges the pat into the existing one, and in both branches it
     * is what refreshes the conversation's digest and bumps it to the top of the homepage list.
     * Cancelling the call therefore removes the message row *and* the list disturbance in one go —
     * neither the conversation-list rewriter nor the per-row notification suppressor can help here,
     * because the row's talker is the *chat*, not the patter.
     *
     * The substituted return value is the method's own no-op result (`Pair.create(0L, 0L)`, taken
     * from its `t8.N0(...)` guard at `nq3/l.java:568`), so every caller sees a shape it already
     * handles: msgId 0 means "nothing was inserted".
     *
     * Only `fromUser` is tested. `talker` is the conversation the pat lands in, and a hidden
     * *conversation* is already handled by the query-time filter; `pattedUser` is frequently the
     * local user, whom we must never treat as hidden.
     *
     * NB this is the **only destructive** surface in 隐藏联系人: everywhere else a hidden contact's
     * content is merely not displayed and comes back verbatim once it is un-hidden, but here the row
     * is never written in the first place, so neither 临时显示 nor removing the contact from the
     * hidden list can recover it. It also means whether a given pat survives depends on the
     * [temporarilyShown] state *at the instant the message arrived*, not at the instant it is read.
     * Documented in the feature description; changing it would require buffering the pats instead.
     */
    private fun hookPatMessage() {
        if (!methodPatMsgInsert.isResolved) {
            Logger.w(TAG, "pat-message insert wasn't resolved; 拍一拍 stays visible")
            return
        }

        track(methodPatMsgInsert.method.hookBefore {
            if (!surfaceOn(HideSurface.PAT)) return@hookBefore
            val fromUser = args[1] as? String ?: return@hookBefore
            if (!isHiddenNow(fromUser)) return@hookBefore

            Logger.d(TAG, "suppressed a pat message from a hidden contact")
            result = android.util.Pair.create(0L, 0L)
        })
    }

    /**
     * `PatMsgExtension.insertPatMsg(String talker, String fromUser, String pattedUser, String
     * suffix, int createTime, long svrId) -> android.util.Pair` — 拍一拍
     * (`nq3/l.java:560` on 8.0.76).
     *
     * `"insert pat msg %d %s %s"` appears in exactly one method per tree (`nq3/l.java:620`);
     * pairing it with the class tag keeps the match method-local.
     */
    private val methodPatMsgInsert by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.PatMsgExtension", "insert pat msg %d %s %s")
        }
    }

    // ── 装配层 / 搜索 / 朋友圈 / 通话 / 访问控制 的宿主锚点 ─────────────────────────────────
    // 判据逐条对齐 WCS 分支 d75ee97c；混淆类名只作文档性引用，主路一律按形状/内容寻址。

    /**
     * `AddressLiveList.e(List snapshotList)` — the 通讯录 MvvmList preprocessor.
     */
    val methodAddressMvvmListPreprocessList by dexMethod {
        matcher {
            declaredClass = "com.tencent.mm.ui.contact.address.AddressLiveList"
            usingEqStrings("snapshotList")
        }
    }

    /**
     * `AtSomeoneLiveList.e(List snapshotList)` — the @成员选择器's MvvmList preprocessor,
     * structurally identical to the 通讯录 one and filtered by the same shared helper.
     */
    val methodAtSomeoneMvvmListPreprocessList by dexMethod(allowFailure = true) {
        matcher {
            declaredClass = "com.tencent.mm.ui.chatting.atsomeone.AtSomeoneLiveList"
            usingEqStrings("snapshotList")
        }
    }

    /**
     * `cc.d(List usernames)` — `SeeRoomMemberUI`'s adapter rebuild (`tc.d` on 8.0.69).
     *
     * Among the classes that carry the `"MicroMsg.SeeRoomMemberUI"` tag (the Activity itself plus its
     * adapter and three listeners) exactly one declares a `void (List)` method: the adapter.
     */
    val methodSeeRoomMemberSetMemberList by dexMethod(allowFailure = true) {
        matcher {
            declaredClass {
                usingEqStrings("MicroMsg.SeeRoomMemberUI")
            }
            paramTypes("java.util.List")
            returnType("void")
        }
    }

    /**
     * `SelectMemberUI.V6()` — the member-username list the @全体成员 / 删除成员 / 邀请 adapters load
     * from (`j7()` on 8.0.69). The class declares exactly one no-argument `List`-returning method.
     */
    val methodSelectMemberUiGetMemberList by dexMethod(allowFailure = true) {
        matcher {
            declaredClass = "com.tencent.mm.chatroom.ui.SelectMemberUI"
            paramCount = 0
            returnType("java.util.List")
        }
    }

    /**
     * `c.r(List)` — `FavoriteAdapter`'s single data-list setter (`c.t(List)` on 8.0.69).
     *
     * `"MicroMsg.FavoriteAdapter"` occurs in exactly one class app-wide. That class declares two
     * `void (List)` methods — `d(List)` and `r(List)` — and only `r` uses the tag (in its catch
     * block), so the tag + shape pair resolves to `r` alone.
     */
    val methodFavoriteAdapterSetDataList by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.FavoriteAdapter")
            paramTypes("java.util.List")
            returnType("void")
        }
    }

    /**
     * `ContactLabelStorage.getUserNameListById(String)` —— 一个标签的成员用户名列表。8.0.76 是
     * `storage/g4.smali:3114` 的 `s2(String): ArrayList`，方法体里那条日志字面量
     * `getUserNameListById() called with: id = [` 是它的身份。
     */
    val methodLabelUserNamesById by dexMethod(allowFailure = true) {
        matcher {
            usingStrings("getUserNameListById() called with")
            paramTypes("java.lang.String")
            returnType = "java.util.ArrayList"
        }
    }

    /**
     * 搜索结果段的接活入口 —— 8.0.76 是 `plugin/fts/ui/a.o0(j23.v)`。
     *
     * 主页搜索每个结果段（联系人 / 聊天记录 / 公众号…）都继承这个基类。唯一稳定的是它打的那条日志
     * 字面量 `"search type %d | result %d"` —— 全 dex 只出现在这一个方法体里（已核）。
     */
    val methodFtsResultSectionReceive by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("search type %d | result %d")
            paramCount = 1
            returnType("void")
        }
    }

    /**
     * 主页搜索「联系人」那几行的适配器（`fm5/u`），以及同族的「会话」结果适配器（`fm5/e`）。
     *
     * 光靠 tag 钉不住：真机 8.0.76 上两个字面量各自命中两个类（适配器 + 回调/监听类），所以要再加
     * 一条结构约束：这个类必须**自己声明** `getView(int, View, ViewGroup)` —— 恰好只有适配器有。
     */
    val classSearchResultAdapter by dexClass(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.SearchResultAdapter")
            methods {
                add {
                    name = "getView"
                    paramTypes("int", "android.view.View", "android.view.ViewGroup")
                    returnType = "android.view.View"
                }
            }
        }
    }

    val classSearchConversationAdapter by dexClass(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.SearchConversationAdapter")
            methods {
                add {
                    name = "getView"
                    paramTypes("int", "android.view.View", "android.view.ViewGroup")
                    returnType = "android.view.View"
                }
            }
        }
    }

    /**
     * `ContactStorage.getNormalContactCount(boolean includeBlack, String[], String...) -> int`
     * (`j4.O` on 8.0.76 `storage/j4.java:460`) — the 通讯录 「N 位联系人」 footer.
     *
     * The result is adjusted rather than its SQL rewritten: the statement ends in a bare
     * `or username = 'weixin'`, so an appended `AND ...` would bind to that OR's right operand.
     */
    val methodNormalContactCount by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings(
                "MicroMsg.ContactStorage",
                "getNormalContactCount, sql:%s, result:%d, includeBlack:%s, time:%d"
            )
        }
    }

    /**
     * The 视频号 like-drawer *refresh* callback — `jd.call(Object)` on 8.0.76.
     *
     * Two methods on the tree pair `"Finder.DrawerPresenter"` with `"[refreshData] Cost="` — the
     * like drawer and the comment drawer — told apart by the builder whose retry-view they drive.
     */
    val methodFinderLikeDrawerRefresh by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings(
                "Finder.DrawerPresenter",
                "[refreshData] Cost=",
                "com/tencent/mm/plugin/finder/view/builder/FinderLikeDrawerBuilder"
            )
        }
    }

    /**
     * The 视频号 like-drawer *load-more* callback — `yc.call(Object)` on 8.0.76.
     *
     * `"Finder.DrawerPresenter"` + `"[loadMoreData] empty!"` matches two methods per tree; the
     * like-drawer one calls `FinderItem.getUnsignedId()` to stamp each entry with its feed id, the
     * other never does — the structural discriminator.
     */
    val methodFinderLikeDrawerLoadMore by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("Finder.DrawerPresenter", "[loadMoreData] empty!")
            invokeMethods {
                add { name = "getUnsignedId" }
                matchType = MatchType.Contains
            }
        }
    }

    /**
     * `fts.logic.q0.p(FTSResult)` — SearchChatroomMemberTask's body, the 群聊内搜索成员 task.
     *
     * `"SearchChatroomMemberTask"` is its `getName()` return value and occurs in exactly one class
     * app-wide; that class declares only `<init>`, `getName()` and `p(FTSResult)`.
     */
    val methodFtsSearchChatroomMemberTask by dexMethod(allowFailure = true) {
        matcher {
            declaredClass {
                usingEqStrings("SearchChatroomMemberTask")
            }
            paramCount = 1
            returnType("void")
        }
    }

    /**
     * `fts.logic.h.p(FTSResult)` — SearchCommonChatroomUserTask, the 共同群聊好友建议 task.
     *
     * The neighbouring tasks `g` and `s0` both report `"SearchCommonChatroomTask"` — the `User`
     * suffix is what makes this one unambiguous.
     */
    val methodFtsSearchCommonChatroomUserTask by dexMethod(allowFailure = true) {
        matcher {
            declaredClass {
                usingEqStrings("SearchCommonChatroomUserTask")
            }
            paramCount = 1
            returnType("void")
        }
    }

    // ── 朋友圈（P4）─────────────────────────────────────────────────────────────────────

    /**
     * `fb4.z0.D0(SnsInfo, SnsObject, Context, rs, boolean, d8, String, Map, Map, List)` —
     * `SnsUtil.snsInfoToSnsStruct`. Turns a post's raw `SnsObject` (attrBuf) into the UI-facing
     * struct for every Moments renderer.
     */
    val methodSnsInfoToSnsStruct by dexMethod {
        matcher {
            usingEqStrings("snsInfoToSnsStruct", "com.tencent.mm.plugin.sns.data.SnsUtil", "mSnsInfo is null, why?")
        }
    }

    /**
     * `ae4.p.d1()` — `ImproveSnsInfo.getSnsObject`（8.0.76 上的实名 `d1`，懒加载包装）。
     *
     * 8.0.76 的 Improve 朋友圈渲染链不走 snsInfoToSnsStruct（真机探测零命中），而是各渲染组件经
     * `d1()` 直接读缓存的 `SnsObject`。该方法只有 UI 读侧调用方，没有写路径经过它。
     */
    val methodImproveSnsInfoGetSnsObject by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings(
                "getSnsObject",
                "getMergeSnsObject",
                "com.tencent.mm.plugin.sns.ui.improve.model.ImproveSnsInfo",
            )
            paramCount = 0
            returnType("com.tencent.mm.protocal.protobuf.SnsObject")
        }
    }

    /**
     * `MvvmList.e(List):List` —— 列表装配的公共入口，也是「隐藏朋友圈动态」唯一不动宿主字段的落点。
     *
     * 8.0.76 链路：`ImproveDataUIC.d7()` 拿到 `MvvmList`，`e(snapshotList)` 把快照映射成 adapter 要
     * 显示的列表，返回值交给 DiffUtil 与当前 `o` 比对后才落进 UI；`f2.getItem` 再从 `o` 里取
     * `ce4/b -> n() -> b1() -> SnsInfo`。所以把返回值换成过滤后的列表，等价于让 DiffUtil 认为
     * 那几条被删除 —— 不需要 `Field.set` 回写 `o`（文档 §三.2 明确把回写列为反面做法）。
     *
     * 锚点用法体里的 `"snapshotList"`（Kotlin `checkNotNullParameter` 的常量）加参数/返回型收窄。
     * 同一个方法被会话、通讯录复用，过滤侧靠「元素能不能解析出 SnsInfo」自证，不看调用方是谁。
     */
    val methodMvvmListSnapshot by dexMethod(allowFailure = true) {
        searchPackages("com.tencent.mm.plugin.mvvmlist")
        matcher {
            usingEqStrings("snapshotList")
            paramCount = 1
            returnType("java.util.List")
        }
    }

    /**
     * `SnsCommentDetailUI.Y7(List, boolean) boolean` — 朋友圈详情页「赞头像条」的装配入口
     * （字符串锚 "setLikedHeader"）。全部 5 个调用点首参都是 LikeUserList，在参数上换成过滤后的
     * 副本即可覆盖整个详情页头部。
     *
     * 不能钩 s5.f/s5.e 的返回值：q2 会把 s5.f 的结果改写后持久化，全局换返回值会把过滤固件化、
     * 污染真实点赞/评论数据。
     */
    val methodSnsDetailSetLikedHeader by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("setLikedHeader", "com.tencent.mm.plugin.sns.ui.SnsCommentDetailUI")
            paramCount = 2
            returnType("boolean")
        }
    }

    /**
     * `SnsCommentDetailUI$CommentListAdapter.<init>(UI, LinkedList comments, LinkedList likes,
     * Activity, String)` — 详情页评论/赞列表的唯一装配点，args[1] = CommentUserList、
     * args[2] = LikeUserList，都是活引用。
     */
    val ctorSnsDetailCommentAdapter by dexConstructor(throwOnFailure = false) {
        matcher {
            declaredClass {
                usingEqStrings("com.tencent.mm.plugin.sns.ui.SnsCommentDetailUI\$CommentListAdapter")
            }
            paramCount(5)
        }
    }

    /**
     * `SnsCommentDetailUI.onSceneEnd(int, int, String, m1)` — 详情页数据就绪回调，把 `s5.f(...)`
     * 新解析的 `CommentUserList`/`LikeUserList` 重新赋给 adapter —— 这层赋值会**覆盖**构造器入口的
     * 过滤，是详情页评论过滤命中却仍可见的真因。匹配：`setListInfo` + `onScene objectDetail` 两个
     * mark 串的交集全 dex 只落在 onSceneEnd。
     */
    val methodSnsDetailOnSceneEnd by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("setListInfo", "onScene objectDetail type:%s, isRequestDetail:%s")
        }
    }

    /**
     * `SnsCommentDetailUI.W7(SnsObject, SnsInfo) void`（反射名 "setGroupIcon"）— 详情页分组
     * 图标的唯一可见性入口。取消整个方法就是干净的视图层隐藏（图标默认 GONE）。
     */
    val methodSnsDetailSetGroupIcon by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("checkEnableShowGroupIconBySnsObject", "com/tencent/mm/plugin/sns/ui/SnsCommentDetailUI")
        }
    }

    /**
     * `ae4.p.X0()` — `ImproveSnsInfo.getShowGroupEnable`，feed 徽标（分组可见图标）的判定谓词。
     *
     * 只对本人发出的动态生效，门控在 ExtFlag 位组合上。stripSnsObject 只清分组列表不清 ExtFlag —
     * 所以 8.0.76 真机上「列表清了徽标还在」。在此把 true 压成 false。
     */
    val methodImproveSnsInfoShowGroupEnable by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("getShowGroupEnable", "com.tencent.mm.plugin.sns.ui.improve.model.ImproveSnsInfo")
            paramCount = 0
            returnType("java.lang.Boolean")
        }
    }

    /**
     * `static void c3.H(c3 netSceneSnsSync, SnsObject snsObject)` — `NetSceneSnsSync`'s inlined
     * `updateSyncDataCache`, the single writer of the 发现 tab's "N 位朋友的新动态" state.
     *
     * Matched on the two-string pair alone, deliberately: the obvious extra anchors
     * ("preRdUsername" etc.) belong to a telemetry block that only exists from 8.0.76 onwards, and
     * this delegate has no `allowFailure` — a 0-hit would mark the whole feature as Failed.
     * `"updateSyncDataCache"` occurs nowhere else in the app.
     */
    val methodSnsSyncUpdateRedDotCache by dexMethod {
        matcher {
            usingEqStrings("updateSyncDataCache", "com.tencent.mm.plugin.sns.model.NetSceneSnsSync")
        }
    }

    // ── 通话（P5）：VoIPMP / ILink（8.0.7x 上真正在跑的栈）───────────────────────────────

    /** `ZIDL_ibmKH7hbMB.ZIDL_FBV(long, int, int, long, long, byte[] username, byte[][], boolean)` */
    val methodVoipMpLaunchIncomingCard by dexMethod {
        matcher {
            // 8.0.76 changed from "launchInComingCardAsync: " to "[volume report] launchInComingCardAsync: "
            usingStrings("MicroMsg.VoIPMP.CoreV2", "launchInComingCardAsync: ")
        }
    }

    /**
     * `mp5.q2.qa(Context, int, is4.r, long, long, String username, ArrayList, boolean)` — the
     * banner/notification/ringtone dispatcher. q2 declares exactly one 8-parameter method.
     */
    val methodVoipMpLaunchBanner by dexMethod {
        matcher {
            declaredClass {
                usingEqStrings("MicroMsg.VoIPMP.Launcher", "closeReceiverBanner")
            }
            paramCount = 8
            returnType("void")
        }
    }

    /** `mp5.q2.Qa()` — "rejectByShortCut", the entry WeChat's own quick-reject uses. */
    val methodVoipMpReject by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.VoIPMP.CoreV2", "rejectByShortCut")
            paramCount = 0
            returnType("void")
        }
    }

    /**
     * `nq5.e.a(String username, boolean videoCall, boolean outCall, long, boolean)` — the incoming
     * ringtone. NB: this is NOT the old `MicroMsg.RingPlayer` / "playSound, type: ..." match, which
     * resolved to the call-ENDED tone and therefore never silenced anything.
     */
    val methodVoipMpStartRing by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.VoIPMPRingtoneController", "startRing() called with: username = ")
        }
    }

    /** `xp5.b.d(String username, boolean, boolean, boolean)` — starts the VoIP foreground service. */
    val methodVoipMpStartFgs by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.VoIPMPVoIPNotificationHelper", "startFGS isBindVoIPForegroundService ")
        }
    }

    /** `mp5.q2.Ii(String toUser, ...)` — VoIPMP call-record insertion (未接听 / 已取消 / duration). */
    val methodVoipMpInsertMsg by dexMethod(allowFailure = true) {
        matcher {
            paramTypes(
                "java.lang.String",
                "boolean",
                "int",
                "long",
                "long",
                "long",
                "int",
            )
            returnType("void")
            usingEqStrings("MicroMsg.VoIPMP.Launcher", "insertMsg() called with: toUser = ")
        }
    }

    // ── multitalk（群通话），VoIPMP multitalk 实验关闭时使用 ─────────────────────────────

    /** `v0.G(MultiTalkGroup)` — MultiTalkManager.onInviteMultiTalk. */
    val methodMultiTalkOnInvite by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings(
                "MicroMsg.MT.MultiTalkManager",
                "onInviteMultiTalk All Var Value:\n isMute: %b isHandsFree: %b isCameraFace: %b multiTalkStatus: %s groupIsNull: %b",
            )
        }
    }

    /**
     * `v0.g(isReject, isMissCall, isPhoneCall, isNetworkError, boolean, boolean)` —
     * exitCurrentMultiTalk. Declared on the same `v0` (MultiTalkManager) as the invite method, so
     * the invite hook's `thisObject` is the receiver to invoke this on — no separate singleton
     * lookup needed.
     */
    val methodExitMultiTalk by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("exitCurrentMultiTalk: isReject %b isMissCall %b isPhoneCall %b isNetworkError %b")
        }
    }

    // ── legacy v2protocal 栈（对端降级时才会走到）───────────────────────────────────────

    /** `nr4.y.x(...)` — the incoming float card. Shared by both stacks, so live on 8.0.76 as well. */
    val methodVoipShowFloatingCard by dexMethod {
        matcher {
            usingEqStrings(".ui.voip.VoipFloatView")
            paramCount = 8
        }
    }

    /**
     * `nr4.y.z(Context, String toUser)` — AnimatedVoipBaseFloatCardManager.showFinishCard, the
     * "已拒绝通话" banner shown *after* a rejection. Distinct from the incoming card.
     *
     * The bare "showFinishCard" string constant occurs only in this method (the lambda classes
     * carry longer `...$showFinishCard$3$2$...` constants, which `usingEqStrings` will not match).
     */
    val methodVoipShowFinishCard by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("showFinishCard", "(Landroid/content/Context;Ljava/lang/String;)V")
            paramCount = 2
        }
    }
    val methodVoipAcceptIncomingCall by dexMethod {
        searchPackages("com.tencent.mm.plugin.voip")
        matcher {
            usingEqStrings("MicroMsg.VoipIncomingCallManager", "acceptIncomingCal, roomInfo:")
        }
    }
    val methodVoipStartAcceptVoip by dexMethod {
        searchPackages("com.tencent.mm.plugin.voip")
        matcher {
            usingEqStrings("MicroMsg.VoipIncomingCallManager", "startAcceptVoIP, roomInfo:")
        }
    }
    val methodVoipServiceExSetInviteContent by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.Voip.VoipServiceEx", "Failed to setInviteContent during calling, status =")
        }
    }
    val methodVoipServiceExReject by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.Voip.VoipServiceEx", "Failed to reject with calling, status =")
        }
    }

    /** `j0.j(String content, a65.j4 addMsg)` — server-pushed `<voipmsg>` bubble (msg type 50). */
    val methodVoipBubbleHandle by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.VoIPBubbleHelper", "handlerBubbleMsg: parse bubble info error")
        }
    }

    /**
     * `b2.d(String talker, String, int, int, String, boolean, k0, f16.l)` — legacy call-record
     * insertion.
     *
     * NB: do NOT match on "insertMsg() called with: voipInfo = " — those strings live in the
     * synthetic Runnable `b2$$a.run()`, which takes ZERO parameters, so the previous matcher made
     * `args[0]` throw on every legacy call record. The callagain URL is unique to b2 itself, and
     * `d` is the only 8-parameter method it declares.
     */
    val methodVoipLegacyInsertMsg by dexMethod(allowFailure = true) {
        matcher {
            declaredClass {
                usingEqStrings("MicroMsg.VoipPluginManager", "weixin://voip/callagain/?username=")
            }
            paramCount = 8
            returnType("void")
        }
    }

    /**
     * `jk5.o4.e7()` — 转发选人面板（`MvvmContactListUI`）的**状态工厂**，每次新建一个 `dk5.n0`
     * 初始状态返回。它上面的 `q` 字段（HashSet）是微信自己的「本次选人屏蔽这些联系人」集合，来源是
     * intent 的 `block_contact` / `Select_block_List`，外加 `vh0.f3.qj()` 这个全局屏蔽服务；
     * `recent/o.invoke()` 建行前逐个 `if (!hashSet.contains(str))` 查的就是它。
     *
     * 所以往里加隐藏联系人是**一处覆盖整个面板所有列表**的做法，比按组件逐个过滤名单/游标靠谱；
     * 而且这个 state 对象是本 Activity 私有的（`new dk5.n0()`），改它结构上碰不到首页会话列表。
     */
    val methodSelectConvStateFactory by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("always_exclude_select_contact", "ForwardParams_ForwardByUIC", "Select_block_List")
            paramCount = 0
        }
    }

    // ── 既没有可改写的查询、也没有可筛的适配器入参的面 ──────────────────────────────────

    /**
     * `RecentForwardInfoStorage`'s `(int, int, int) -> List` read — 转发 -> 最近转发.
     */
    val methodRecentForwardList by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.RecentForwardInfoStorage", "start query frequentCount:")
            returnType("java.util.List")
            paramTypes("int", "int", "int")
        }
    }

    /**
     * `CleanChattingAdapter.getView(int, View, ViewGroup) -> View` — 存储空间 -> 聊天记录管理.
     *
     * Only resolved to name the adapter class: its rows are never handed over through a setter, so
     * the hook itself lands on `BaseAdapter.notifyDataSetChanged` with an `isInstance` guard.
     */
    val methodStorageAdapterGetView by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.CleanChattingAdapter", "get item is null. [%d]")
            returnType("android.view.View")
            paramTypes("int", "android.view.View", "android.view.ViewGroup")
        }
    }

    /**
     * 状态's `(Context, List<group>) -> List<group layout>` — turns the topic groups into the
     * per-topic avatar rows. `"arrow@name"` is a layout constant carried by this method alone.
     */
    val methodStatusGroupLayout by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("arrow@name")
            returnType("java.util.List")
            paramTypes("android.content.Context", "java.util.List")
        }
    }

    // ── 资料模拟非好友 / 拦截提交加好友（P6）────────────────────────────────────────────

    /**
     * The 发送 button on WeChat's 验证 page: `SayHiWithSnsPermissionUI3$5.onClick(View)`.
     *
     * The listener is a synthetic class, so its own name is the only stable anchor a string query
     * can use; the log line next to it belongs to this method alone.
     */
    val methodVerifySubmit by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings(
                "com/tencent/mm/plugin/profile/ui/SayHiWithSnsPermissionUI3$5",
                "mCommitBtn onClick() called needVerify:%s userName:%s",
            )
            returnType("void")
            paramTypes("android.view.View")
        }
    }

    // endregion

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
            if (activity is LauncherUI) {
                installTitleGestures(activity)
                refreshHomeDot()
            }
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
    private fun installTitleGestures(activity: Activity, attempt: Int = 0) {
        val titleView = findHomeTitle(activity)
        if (titleView == null) {
            // The home fragment's view tree is not attached yet on the first resume — the title
            // only shows up a beat later (the home-dot painter finds it from its own delayed post,
            // and never logs this failure). Retry within this resume instead of waiting for the
            // next one; a destroyed activity stops the chain.
            if (attempt < 8 && !activity.isDestroyed) {
                awayHandler.postDelayed(
                    { if (!activity.isDestroyed) installTitleGestures(activity, attempt + 1) },
                    400L,
                )
            } else {
                Logger.w(TAG, "home-screen title not found; 长按/三击 gestures stay unavailable")
            }
            return
        }
        if (!gesturedTitles.add(activity)) return
        Logger.d(TAG, "title gestures attached: ${titleView.width}x${titleView.height} in ${titleView.parent?.javaClass?.name}")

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

    private const val TOOLBAR_CLASS = "androidx.appcompat.widget.Toolbar"

    /**
     * The title the two reveal gestures hang on. `findViewById(android.R.id.text1)` is not usable
     * here: the home page carries several text1 views (title bar and search row) and tree order
     * picks the wrong one about half the time, which is why a long press on the real title did
     * nothing. Same structural rule as the home-dot painter: the title must descend from an
     * androidx Toolbar; among those, the topmost one wins.
     */
    private fun findHomeTitle(activity: Activity): TextView? {
        val decor = activity.window?.decorView ?: return null
        var best: TextView? = null
        var bestY = Int.MAX_VALUE
        val stack = ArrayDeque<View>()
        stack.addLast(decor)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            if (node is ViewGroup) {
                for (index in 0 until node.childCount) stack.addLast(node.getChildAt(index))
            }
            if (node is TextView && node.id == android.R.id.text1 && node.isShown &&
                node.width > 0 && node.isInToolbar()
            ) {
                val y = IntArray(2).also { node.getLocationInWindow(it) }[1]
                if (y < bestY) {
                    bestY = y
                    best = node
                }
            }
        }
        return best
    }

    private fun View.isInToolbar(): Boolean {
        var node: ViewParent? = parent
        while (node is View) {
            var type: Class<*>? = node.javaClass
            while (type != null) {
                if (type.name == TOOLBAR_CLASS) return true
                type = type.superclass
            }
            node = node.parent
        }
        return false
    }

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
        // 显示锁生效时列表本来就是可见的，此时 #hide 应当真的隐藏，而不是提示「没有临时显示」。
        if (!temporarilyShown && !scheduleShown) {
            showToast(context, context.getString(R.string.contacts_hide_nothing_to_restore))
            return
        }
        temporarilyShown = false
        if (scheduleShown) {
            scheduleShown = false
            if (!awayHidden) enterAwayHidden()
        }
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
