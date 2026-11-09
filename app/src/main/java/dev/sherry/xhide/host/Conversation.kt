package dev.sherry.xhide.host

import android.os.Handler
import android.os.Looper
import dev.sherrys8.reflekt.reflekt
import dev.sherrys8.reflekt.utils.createInstance
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Service
import dev.sherry.xhide.core.dexClass
import dev.sherry.xhide.core.dexMethod
import java.lang.reflect.Modifier

/**
 * Conversation-level host operations: muting a contact and asking the conversation list to reload.
 *
 * Group chats are deliberately not handled here — the hidden list only ever contains individual
 * contacts, and muting a group goes through a completely different server operation.
 */
object Conversation : Service() {

    private const val TAG = "Conversation"

    override val ownerName: String get() = TAG

    /** Event type 5 is WeChat's own "reload everything" notification. */
    private const val EVENT_FULL_RELOAD = 5

    private val mainHandler = Handler(Looper.getMainLooper())

    private val methodServiceManagerGetService by dexMethod {
        matcher {
            modifiers(Modifier.STATIC)
            paramTypes(Class::class.java)
            usingEqStrings("calling getService(...)")
        }
    }

    private val classStorageFeatureService by dexClass {
        searchPackages("com.tencent.mm.plugin.messenger.foundation")
        matcher {
            addMethod {
                returnType {
                    usingEqStrings("PRAGMA table_info( contact_ext )")
                }
            }
            addMethod {
                returnType {
                    usingEqStrings("MicroMsg.MsgInfoStorage", "deleted dirty msg ,count is %d")
                }
            }
            addMethod {
                returnType {
                    usingEqStrings("PRAGMA table_info( rconversation)")
                }
            }
        }
    }

    private val classConversationStorage by dexClass {
        searchPackages("com.tencent.mm.storage")
        matcher {
            usingEqStrings("rconversation", "PRAGMA table_info( rconversation)")
        }
    }

    private val methodSetDnd by dexMethod {
        matcher {
            usingEqStrings(
                "MicroMsg.OpenImOpLogLogic",
                "OpenImOpLogLogic OpenIMModContactMuteOplog username:%s switch add"
            )
        }
    }

    private val methodSetNoDnd by dexMethod {
        matcher {
            usingEqStrings(
                "MicroMsg.OpenImOpLogLogic",
                "OpenImOpLogLogic OpenIMModContactMuteOplog username:%s switch cancel"
            )
        }
    }

    /**
     * Declared on ConversationStorage's *superclass*, so the name is taken from Dex metadata rather
     * than assumed. Absent on some builds, which only costs the refresh, not the correctness.
     */
    val methodNotifyConversationChanged by dexMethod(allowFailure = true) {
        matcher {
            declaredClass(classConversationStorage.clazz.superclass.name)
            paramCount = 3
            paramTypes("int", classConversationStorage.clazz.superclass.name, "java.lang.Object")
            returnType(Void.TYPE)
        }
    }

    /** `ConversationStorage.updateUnreadByTalker(String)` — zeroes the unread count and marks the
     *  messages read. A real, irreversible database write: only the 未读角标 surface may call it. */
    private val methodUpdateUnreadByTalker by dexMethod(allowFailure = true) {
        matcher {
            declaredClass(classConversationStorage.clazz.name)
            usingEqStrings("MicroMsg.ConversationStorage", "updateUnreadByTalker %s")
        }
    }

    private val storageFeatureService: Any
        get() = methodServiceManagerGetService.method.invoke(null, classStorageFeatureService.clazz)!!

    private val conversationStorage: Any by lazy {
        storageFeatureService.reflekt()
            .firstMethod {
                parameterCount = 0
                returnType = classConversationStorage.clazz
            }.invoke()!!
    }

    override fun install() {
        Logger.d(TAG, "conversation service ready for use")
    }

    /**
     * The host method takes a contact stub, not a wxid. WeChat builds that stub from the wxid in its
     * own constructors, so constructing one the same way is the cheapest correct argument.
     */
    fun setDnd(wxId: String, dnd: Boolean) {
        val stub = methodSetDnd.method.parameterTypes[0].createInstance(wxId)
        if (dnd) {
            methodSetDnd.method.invoke(null, stub, true)
        } else {
            methodSetNoDnd.method.invoke(null, stub, true)
        }
    }

    /**
     * Must be on the main thread: WeChat's storage dispatcher invokes some listeners synchronously
     * on the calling thread, and a background caller would then mutate list adapters off-main and
     * trip ListView's "content of the adapter has changed but ListView did not receive a
     * notification" crash.
     */
    fun reloadConversations() {
        mainHandler.post { notifyConversationChanged("", EVENT_FULL_RELOAD) }
    }

    fun markAsRead(talker: String) {
        if (!methodUpdateUnreadByTalker.isResolved) return
        runCatching { methodUpdateUnreadByTalker.method.invoke(conversationStorage, talker) }
            .onSuccess { Logger.d(TAG, "marked $talker as read") }
            .onFailure { Logger.w(TAG, "exception while updating unread count for $talker", it) }
    }

    private fun notifyConversationChanged(talker: String, eventType: Int) {
        if (!methodNotifyConversationChanged.isResolved) return
        methodNotifyConversationChanged.method.invoke(conversationStorage, eventType, conversationStorage, talker)
    }
}
