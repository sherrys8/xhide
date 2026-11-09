package dev.sherry.xhide.host

import android.text.Editable
import android.text.TextWatcher
import dev.sherrys8.reflekt.reflekt
import dev.sherrys8.reflekt.utils.toClass
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Service
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.core.hostClassLoader
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The chat input bar: which conversation is open, and every keystroke in its edit text.
 *
 * The watcher is attached per ChatFooter on attach, because that is the only moment the real input
 * field exists. The field is found by shape — whichever field value exposes `addTextChangedListener`
 * — because the obfuscated name changes between builds and the class also holds an unrelated
 * voice-to-text EditText that stays null until the mic is tapped.
 */
object InputBar : Service() {

    private const val TAG = "InputBar"

    override val ownerName: String get() = TAG

    private const val CHAT_FOOTER_CLASS = "com.tencent.mm.pluginsdk.ui.chat.ChatFooter"

    fun interface Listener {
        fun onTextChanged(footer: Any, text: String)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val hookedFooters = Collections.newSetFromMap(WeakHashMap<Any, Boolean>())

    /**
     * Talker of the most recently bound footer. WeChat never clears it when leaving a chat, so
     * consumers must confirm they are actually looking at a conversation before trusting it.
     */
    var currentTalker: String = ""
        private set

    /** Fires when WeChat binds a footer to a conversation, i.e. when a chat is opened. */
    fun interface TalkerListener {
        fun onTalkerChanged(talker: String)
    }

    private val talkerListeners = CopyOnWriteArrayList<TalkerListener>()

    /**
     * footer -> the live text buffer handed to the watcher. Commands arrive from afterTextChanged, so
     * they have to be erased before they can ever be sent, and they are erased through this buffer
     * rather than through the field object: the runtime class is WeChat's own MMFlexEditText, not an
     * android.widget.EditText, so a cast to EditText quietly yields null and nothing is cleared.
     */
    private val buffers = WeakHashMap<Any, Editable>()

    fun clearText(footer: Any) {
        buffers[footer]?.let { buffer -> buffer.replace(0, buffer.length, "") }
    }

    fun addTalkerListener(listener: TalkerListener) {
        talkerListeners.addIfAbsent(listener)
    }

    fun removeTalkerListener(listener: TalkerListener) {
        talkerListeners.remove(listener)
    }

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    override fun install() {
        val footerClass = CHAT_FOOTER_CLASS.toClass(hostClassLoader)

        footerClass.reflekt()
            .firstMethod {
                name = "onAttachedToWindow"
                parameterCount = 0
            }.self.hookAfter {
                val footer = thisObject ?: return@hookAfter

                if (!hookedFooters.add(footer)) return@hookAfter

                val field = footer.reflekt().firstField {
                    type { clazz ->
                        clazz.isInterface && clazz.declaredMethods.any { it.name == "addTextChangedListener" }
                    }
                }.get() ?: return@hookAfter

                field.reflekt()
                    .firstMethod {
                        name = "addTextChangedListener"
                        superclass()
                    }.invoke(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                        override fun afterTextChanged(s: Editable?) {
                            if (s != null) buffers[footer] = s
                            val text = s?.toString() ?: ""
                            listeners.forEach { listener ->
                                try {
                                    listener.onTextChanged(footer, text)
                                } catch (error: Throwable) {
                                    Logger.e(TAG, "input bar listener failed", error)
                                }
                            }
                        }
                    })

                Logger.d(TAG, "attached text watcher to ${field.javaClass.name}")
            }

        footerClass.reflekt()
            .firstMethod { name = "setUserName" }.self.hookAfter {
                val talker = args[0] as? String
                if (talker.isNullOrEmpty()) return@hookAfter
                currentTalker = talker
                talkerListeners.forEach { listener ->
                    try {
                        listener.onTalkerChanged(talker)
                    } catch (error: Throwable) {
                        Logger.e(TAG, "talker listener failed", error)
                    }
                }
            }
    }
}
