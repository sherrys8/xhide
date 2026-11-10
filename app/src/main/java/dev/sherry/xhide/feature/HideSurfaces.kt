package dev.sherry.xhide.feature

import dev.sherry.xhide.R
import dev.sherry.xhide.core.Prefs

/** The six groups the settings dialog is organised into, in the order they appear. */
enum class SurfaceGroup(val titleRes: Int) {
    CONVERSATIONS(R.string.settings_group_conversations),
    CONTACTS(R.string.settings_group_contacts),
    MOMENTS(R.string.settings_group_moments),
    CALL(R.string.settings_group_call),
    ACCESS(R.string.settings_group_access),
    OTHERS(R.string.settings_group_others),
}

/**
 * One switch per surface. Every hook body reads its switch here rather than caching it, so flipping
 * a switch applies on the next render without restarting WeChat.
 *
 * All of them default to off: turning on 密友 and picking names must not silently hide anything
 * until the user says which surfaces they care about. Every surface carries a one-line description
 * in the drill-in list; the three destructive ones spell out their cost (用户 2026-11-08 要求全部补齐).
 */
enum class HideSurface(
    val prefKey: String,
    val group: SurfaceGroup,
    val labelRes: Int,
    val descriptionRes: Int,
) {
    // 会话与消息
    CONVERSATIONS(
        "hide_surface_conversations",
        SurfaceGroup.CONVERSATIONS,
        R.string.surface_conversations,
        R.string.surface_conversations_desc,
    ),
    UNREAD(
        "hide_surface_unread",
        SurfaceGroup.CONVERSATIONS,
        R.string.surface_unread,
        R.string.surface_unread_desc,
    ),
    MUTE(
        "hide_surface_mute",
        SurfaceGroup.CONVERSATIONS,
        R.string.surface_mute,
        R.string.surface_mute_desc,
    ),
    NOTIFICATIONS(
        "hide_surface_notifications",
        SurfaceGroup.CONVERSATIONS,
        R.string.surface_notifications,
        R.string.surface_notifications_desc,
    ),
    HOME_DOT(
        "hide_surface_home_dot",
        SurfaceGroup.CONVERSATIONS,
        R.string.surface_home_dot,
        R.string.surface_home_dot_desc,
    ),
    TEAM_SUMMARY(
        "hide_surface_team_summary",
        SurfaceGroup.CONVERSATIONS,
        R.string.surface_team_summary,
        R.string.surface_team_summary_desc,
    ),
    PAT(
        "hide_surface_pat",
        SurfaceGroup.CONVERSATIONS,
        R.string.surface_pat,
        R.string.surface_pat_desc,
    ),

    // 通讯录与搜索
    CONTACTS(
        "hide_surface_contacts",
        SurfaceGroup.CONTACTS,
        R.string.surface_contacts,
        R.string.surface_contacts_desc,
    ),
    CONTACT_LABEL(
        "hide_surface_contact_label",
        SurfaceGroup.CONTACTS,
        R.string.surface_contact_label,
        R.string.surface_contact_label_desc,
    ),
    NEW_FRIENDS(
        "hide_surface_new_friends",
        SurfaceGroup.CONTACTS,
        R.string.surface_new_friends,
        R.string.surface_new_friends_desc,
    ),
    GROUP_MEMBERS(
        "hide_surface_group_members",
        SurfaceGroup.CONTACTS,
        R.string.surface_group_members,
        R.string.surface_group_members_desc,
    ),
    SEARCH(
        "hide_surface_search",
        SurfaceGroup.CONTACTS,
        R.string.surface_search,
        R.string.surface_search_desc,
    ),

    // 朋友圈与视频号
    MOMENTS(
        "hide_surface_moments",
        SurfaceGroup.MOMENTS,
        R.string.surface_moments,
        R.string.surface_moments_desc,
    ),
    MOMENTS_INLINE(
        "hide_surface_moments_inline",
        SurfaceGroup.MOMENTS,
        R.string.surface_moments_inline,
        R.string.surface_moments_inline_desc,
    ),
    MOMENTS_FEED(
        "hide_surface_moments_feed",
        SurfaceGroup.MOMENTS,
        R.string.surface_moments_feed,
        R.string.surface_moments_feed_desc,
    ),
    GROUP_ICON(
        "hide_surface_group_icon",
        SurfaceGroup.MOMENTS,
        R.string.surface_group_icon,
        R.string.surface_group_icon_desc,
    ),
    DISCOVER(
        "hide_surface_discover",
        SurfaceGroup.MOMENTS,
        R.string.surface_discover,
        R.string.surface_discover_desc,
    ),
    FINDER_LIKE(
        "hide_surface_finder_like",
        SurfaceGroup.MOMENTS,
        R.string.surface_finder_like,
        R.string.surface_finder_like_desc,
    ),

    // 其他入口
    FAVORITES(
        "hide_surface_favorites",
        SurfaceGroup.OTHERS,
        R.string.surface_favorites,
        R.string.surface_favorites_desc,
    ),
    EXDEVICE(
        "hide_surface_exdevice",
        SurfaceGroup.OTHERS,
        R.string.surface_exdevice,
        R.string.surface_exdevice_desc,
    ),
    RECENT_FORWARD(
        "hide_surface_recent_forward",
        SurfaceGroup.OTHERS,
        R.string.surface_recent_forward,
        R.string.surface_recent_forward_desc,
    ),
    STORAGE_MANAGE(
        "hide_surface_storage_manage",
        SurfaceGroup.OTHERS,
        R.string.surface_storage_manage,
        R.string.surface_storage_manage_desc,
    ),
    STATUS(
        "hide_surface_status",
        SurfaceGroup.OTHERS,
        R.string.surface_status,
        R.string.surface_status_desc,
    ),

    // 通话
    VOIP(
        "hide_surface_voip",
        SurfaceGroup.CALL,
        R.string.surface_voip,
        R.string.surface_voip_desc,
    ),

    // 访问控制
    BLOCK_CHAT(
        "hide_surface_block_chat",
        SurfaceGroup.ACCESS,
        R.string.surface_block_chat,
        R.string.surface_block_chat_desc,
    ),
    BLOCK_PROFILE(
        "hide_surface_block_profile",
        SurfaceGroup.ACCESS,
        R.string.surface_block_profile,
        R.string.surface_block_profile_desc,
    ),
    PROFILE_STRANGER(
        "hide_surface_profile_stranger",
        SurfaceGroup.ACCESS,
        R.string.surface_profile_stranger,
        R.string.surface_profile_stranger_desc,
    ),
    BLOCK_FRIEND_REQUEST(
        "hide_surface_block_friend_request",
        SurfaceGroup.ACCESS,
        R.string.surface_block_friend_request,
        R.string.surface_block_friend_request_desc,
    ),
    PROFILE_MOMENTS_ENTRY(
        "hide_surface_profile_moments_entry",
        SurfaceGroup.ACCESS,
        R.string.surface_profile_moments_entry,
        R.string.surface_profile_moments_entry_desc,
    ),
    ;
}

/** Read inside every hook body, so flipping a switch applies on the next render. */
fun surfaceOn(surface: HideSurface): Boolean = Prefs.getBool(surface.prefKey, false)

fun setSurfaceOn(surface: HideSurface, enabled: Boolean) = Prefs.putBool(surface.prefKey, enabled)