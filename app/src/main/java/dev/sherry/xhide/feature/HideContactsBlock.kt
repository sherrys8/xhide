package dev.sherry.xhide.feature

import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.hookBefore
import dev.sherrys8.reflekt.reflekt

private const val TAG = "HideContactsBlock"

private const val CHATTING_UI = "com.tencent.mm.ui.chatting.ChattingUI"
private const val CONTACT_INFO_UI = "com.tencent.mm.plugin.profile.ui.ContactInfoUI"

/**
 * 禁止进入聊天 / 禁止查看资料.
 *
 * Two independent gates, switched by [HideSurface.BLOCK_CHAT] and [HideSurface.BLOCK_PROFILE]:
 * a hidden contact's chat cannot be opened, and its profile page closes as soon as it appears.
 * The decision is made per entry, against the hidden set and [HideContacts.isHiddenNow], so 临时显示
 * lifts the block exactly like it lifts every other surface.
 *
 * Both gates are silent. 「该联系人已隐藏」 is itself a tell — a toast that names the block defeats the
 * point of hiding the contact — and a page that simply does not open reads the same as one the user
 * never managed to reach.
 *
 * Blocked in two places, because neither alone covers every entry:
 *
 * - the host's own `startActivity`/`startActivityForResult` (hooked on [Activity] and
 *   [ContextWrapper], the two classes that carry the overloads everything funnels through), so the
 *   chat/profile Activity is never created in the first place: no flicker, no data loaded. This is
 *   the path hit by tapping a search result, a Moments avatar, a forwarded card, etc.
 * - `Activity.onCreate` covers launches that never pass through the host's own `startActivity` —
 *   most notably the notification tray, which starts the Activity from the system process.
 *   `finish()` there still lets the page appear for one frame, but it leaves nothing usable behind.
 *
 * The `onCreate` hook lands on the framework method rather than on the two Activity classes on
 * purpose: `ContactInfoUI` is only a compile-time stub (no members), and `ChattingUI` may or may not
 * declare `onCreate` itself depending on the version, whereas every Activity must call
 * `Activity.onCreate` — so one hook with a class-name check is both version-proof and cheaper than
 * two reflection lookups that can silently 0-hit.
 */
fun HideContacts.installBlockHooks() {
    // Host-side startActivity interception. Hooked inline rather than through a shared
    // start-activity service: xhide has no other consumer, and a service would only add an
    // indirection to the same two hooks.
    listOf(
        Activity::class.java,
        ContextWrapper::class.java,
    ).forEach { clazz ->
        clazz.declaredMethods.forEach { member ->
            if (member.name != "startActivity" && member.name != "startActivityForResult") {
                return@forEach
            }
            track(member.hookBefore {
                if (!isActive) return@hookBefore
                val intent = args.firstOrNull { it is Intent } as? Intent ?: return@hookBefore
                if (!blocksOpening(intent.component?.className, intent)) return@hookBefore

                // startActivity/startActivityForResult return void: assigning a result (null
                // included) is what tells the bridge to skip the original call.
                result = null
                Logger.i(TAG, "blocked startActivity to ${intent.component?.className} for a hidden contact")
            })
        }
    }

    // `onCreate(Bundle)` specifically: `Activity` also declares `onCreate(Bundle, PersistableBundle)`,
    // and the framework only calls that one when there is saved persistable state, so binding to it
    // by name alone would silently never fire.
    track(Activity::class.reflekt().firstMethod {
        name = "onCreate"
        parameters(Bundle::class)
    }.self.hookBefore {
        val activity = thisObject as Activity
        if (!blocksOpening(activity.javaClass.name, activity.intent)) return@hookBefore

        Logger.i(TAG, "closing ${activity.javaClass.simpleName} for a hidden contact")
        activity.finish()
    })
}

/**
 * Whether opening [className] with [intent] would reach a hidden contact's chat or profile.
 *
 * The two Activities take the wxid as a plain string extra; their own names are the only stable
 * anchors (`ChattingUI`/`ContactInfoUI` are both unobfuscated and have been for every supported
 * version). A missing component or extra means the target cannot be identified, so the call is let
 * through rather than blocked blind.
 */
private fun blocksOpening(className: String?, intent: Intent): Boolean {
    val (surface, extra) = when (className) {
        CHATTING_UI -> HideSurface.BLOCK_CHAT to "Chat_User"
        CONTACT_INFO_UI -> HideSurface.BLOCK_PROFILE to "Contact_User"
        else -> return false
    }
    if (!surfaceOn(surface)) return false

    val wxId = intent.getStringExtra(extra) ?: return false
    return HideContacts.isHiddenNow(wxId)
}
