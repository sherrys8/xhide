package dev.sherry.xhide.feature

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.BaseAdapter
import com.tencent.mm.plugin.profile.ui.ContactInfoUI
import dev.sherry.xhide.R
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.core.hookBefore
import dev.sherry.xhide.core.showToast
import dev.sherrys8.reflekt.reflekt
import dev.sherrys8.reflekt.utils.isSubclassOf
import dev.sherrys8.reflekt.utils.makeAccessible

private const val TAG = "HideContacts.Profile"

/**
 * The host's own 「添加到通讯录」 row.
 *
 * `ContactInfoUI` builds it on every profile and hides it while the contact is a friend, so revealing
 * it is one `hidePreference(key, false)` call rather than an injected row — and the native row keeps
 * the native click target, which opens WeChat's own 验证 page.
 */
private const val ADD_CONTACT_KEY = "contact_profile_add_contact"

private const val CONTACT_INFO_UI = "com.tencent.mm.plugin.profile.ui.ContactInfoUI"

/**
 * Rows a friend's profile has but a stranger's does not.
 *
 * Taken from the donor implementation (vxMyfy `GroupProfileFeature`) rather than derived here: the
 * page keys are layout identities, not something that can be re-derived from a class shape, and the
 * set covers both the action rows and the friend-only information rows. `contact_profile_add_contact`
 * is deliberately absent — that is the row a simulated profile is supposed to offer.
 */
private val FRIEND_ONLY_PROFILE_KEYS = listOf(
    "contact_profile_send",
    "contact_profile_voip",
    "contact_profile_multi_button",
    "contact_profile_say_hi",
    "contact_profile_accept_contact",
    "contact_profile_accept_contact_by_wework",
    "contact_profile_setting_permission",
    "contact_profile_setting_desc",
    "contact_profile_label",
    "contact_profile_phone",
    "contact_profile_desc",
)

/**
 * 资料页的朋友圈入口。两个 key 各属一代资料页：`contact_info_sns` 是旧 ContactInfoUI.
 * onPreferenceTreeClick 的 key（8.0.76 :8400），`contact_profile_sns` 是 `use_new_profile=true`
 * （默认开）时新资料页控制器 profile/e0.K5 用的 key —— 上一版只带了旧 key，新页其它行都藏了、
 * 唯独朋友圈入口留在屏上（2026-11-05 真机第 4 条反馈）。
 *
 * 单独成组、由 [HideSurface.PROFILE_MOMENTS_ENTRY] 门控，不再跟着「资料模拟非好友」走。
 */
private val MOMENTS_ENTRY_KEYS = listOf(
    "contact_info_sns",
    "contact_profile_sns",
)

/**
 * 资料模拟非好友 / 拦截提交加好友.
 *
 * Two switches, both opt-in, sharing one idea: a hidden contact should look and behave like someone
 * who was never added.
 *
 * **资料模拟非好友** reworks the contact profile page. Friend-only rows are hidden through the
 * preference screen's own hide method, the host's own 「添加到通讯录」 row is revealed by the same call.
 * Nothing about the actual relationship changes — the chat and the database row are untouched, which
 * is also why 临时显示 lifts the whole simulation ([HideContacts.isHiddenNow] is the single predicate).
 *
 * **拦截提交加好友** covers the other half: the add row opens WeChat's own 验证 page so the flow looks
 * native, but the commit button's `onClick` is cancelled before it can send anything. The page then
 * toasts 「已发送」 and closes. A friend request to a hidden contact never leaves the device, no matter
 * which entry opened that page.
 *
 * xhide deliberately does not port WcS's WeContactPrefsScreenApi click gate: without that
 * row-injection framework there is no second leg to stand on, so a row the hide call could not reach
 * simply stays visible and clickable. The failure mode is documented ("looks normal, opens the row")
 * instead of "fails closed" — the hide call is resolved by signature only and verified on 8.0.76.
 *
 * Neither feature needs a new process, a host restart, or a stored state beyond the two surface
 * switches: the page is rebuilt on every open, so a flip applies to the next profile.
 */
fun HideContacts.installProfileHooks() {
    hookSimulatedProfileRows()
    hookFriendRequestSubmit()
}

/**
 * Whether [activity] is a hidden contact's profile that the given [surface] should act on.
 *
 * `ContactInfoUI` only: a group's own profile (`ChatroomInfoUI`) must keep its rows even when the
 * group itself is hidden.
 */
private fun hiddenContactProfile(activity: Activity, surface: HideSurface): Boolean {
    if (!HideContacts.isActive) return false
    // Compared by name rather than with `is ContactInfoUI`: the stub has no superclass, so an `is`
    // check here is provably true at compile time and rejected by the compiler.
    if (activity.javaClass.name != CONTACT_INFO_UI) return false
    if (!surfaceOn(surface)) return false

    val wxId = activity.currentWxId ?: return false
    return HideContacts.isHiddenNow(wxId)
}

/** 资料模拟非好友是否作用在这个资料页上。 */
private fun isSimulatedStranger(activity: Activity): Boolean =
    hiddenContactProfile(activity, HideSurface.PROFILE_STRANGER)

/** 「隐藏资料页朋友圈入口」是否作用在这个资料页上——独立于模拟非好友。 */
private fun isMomentsEntryHidden(activity: Activity): Boolean =
    hiddenContactProfile(activity, HideSurface.PROFILE_MOMENTS_ENTRY)

/** The wxid an Activity was launched with, by any of the host's own extra names. */
private val Activity.currentWxId: String?
    get() {
        return intent.getStringExtra("Contact_User")
            ?: intent.getStringExtra("RoomInfo_Id")
            ?: intent.getStringExtra("room_name")
            ?: intent.getStringExtra("Contact_ChatRoomId")
            ?: intent.getStringExtra("Chat_User")
    }

/**
 * Hides the friend-only rows of a simulated profile and reveals the host's own add-contact row.
 *
 * WeChat's preference screen exposes `hidePreference(String, boolean)` — the same call its own pages
 * use — which keeps the row's bookkeeping (position, separators, adapter notify) inside the host. It
 * is found by parameter list only: both the name and the return type are obfuscated host classes that
 * differ per version, and demanding `void` here made the lookup miss on 8.0.76 and left every
 * friend-only row on screen. The resolved name is logged because a signature-only match is the kind
 * of thing that needs to be checkable from a device log.
 *
 * A miss leaves the rows visible; the page degrades to "looks normal, opens the row".
 */
private fun HideContacts.hookSimulatedProfileRows() {
    val initView = ContactInfoUI::class.reflekt().firstMethodOrNull { name = "initView" }
    if (initView == null) {
        Logger.w(TAG, "ContactInfoUI initView wasn't resolved; profile rows stay visible")
        return
    }
    track(initView.self.hookAfter {
        val activity = thisObject as Activity
        val stranger = isSimulatedStranger(activity)
        val momentsEntry = isMomentsEntryHidden(activity)
        if (!stranger && !momentsEntry) return@hookAfter

        val screen = activity.reflekt()
            .firstMethod {
                name = "getPreferenceScreen"
                superclass()
            }.invoke() ?: return@hookAfter

        val hidePreference = screen.javaClass.reflekt()
            .firstMethodOrNull {
                parameters(String::class, Boolean::class)
                superclass()
            }?.self

        if (hidePreference == null) {
            Logger.w(
                TAG,
                "preference screen ${screen.javaClass.name} has no (String, boolean) row switch; rows stay visible",
            )
            return@hookAfter
        }

        Logger.d(TAG, "row switch is ${screen.javaClass.name}.${hidePreference.name}")
        if (stranger) {
            FRIEND_ONLY_PROFILE_KEYS.forEach { hidePreference.invoke(screen, it, true) }
            hidePreference.invoke(screen, ADD_CONTACT_KEY, false)
        }
        if (momentsEntry) {
            MOMENTS_ENTRY_KEYS.forEach { hidePreference.invoke(screen, it, true) }
        }
        (screen as BaseAdapter).notifyDataSetChanged()
    })
}

/**
 * Swallows the friend request commit on WeChat's verify page.
 *
 * Cancelling `onClick` is the whole interception: the request is built and sent inside that body, so
 * there is nothing to clean up afterwards. The toast/finish pair exists only so the user sees the
 * same outcome as a real send — a deliberate simulation, not an error state.
 *
 * The page is reached from the click listener's own Activity field; the listener is an inner class of
 * the page on every version we have seen, and if it ever is the page itself `thisObject` already is
 * the Activity.
 */
private fun HideContacts.hookFriendRequestSubmit() {
    if (!methodVerifySubmit.isResolved) {
        Logger.w(TAG, "verify page submit wasn't resolved; friend requests to hidden contacts aren't intercepted")
        return
    }

    val pageField = methodVerifySubmit.method.declaringClass.reflekt()
        .firstFieldOrNull { type { it isSubclassOf Activity::class } }
        ?.self
        ?.makeAccessible()

    track(methodVerifySubmit.method.hookBefore {
        if (!surfaceOn(HideSurface.BLOCK_FRIEND_REQUEST)) return@hookBefore

        val page = when {
            thisObject is Activity -> thisObject as Activity
            pageField != null -> pageField.get(thisObject) as? Activity
            else -> null
        } ?: return@hookBefore

        val wxId = page.intent.getStringExtra("Contact_User") ?: return@hookBefore
        if (!isHiddenNow(wxId)) return@hookBefore

        result = null
        Logger.i(TAG, "intercepted a friend request to a hidden contact")
        showToast(page, page.getString(R.string.contacts_hide_request_sent))
        page.finish()
    })
}
