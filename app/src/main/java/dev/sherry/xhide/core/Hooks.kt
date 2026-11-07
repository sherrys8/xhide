package dev.sherry.xhide.core

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Executable
import java.lang.reflect.Member
import java.util.concurrent.ConcurrentHashMap

/**
 * libxposed hook dispatch for this module.
 *
 * Callbacks are grouped per (member, priority) exactly like WcS does, so the framework keeps
 * ordering hooks of different priorities relative to every other hook. Within a group, before runs
 * in registration order, after runs in reverse (innermost first), and setting `result` skips the
 * original call — those are the semantics the feature layer relies on.
 */
object Hooks {

    private const val TAG = "Hooks"

    private lateinit var module: XposedModule

    private val registry = ConcurrentHashMap<Key, Holder>()

    fun init(module: XposedModule) {
        this.module = module
    }

    /**
     * libxposed's own Hooker is a Kotlin interface, so a lambda cannot be passed to intercept()
     * directly — this single-abstract-method shim is what makes the callback constructible.
     */
    fun interface Hooker : XposedInterface.Hooker {
        @Throws(Throwable::class)
        override fun intercept(chain: XposedInterface.Chain): Any?
    }

    interface Param {
        val member: Member
        val thisObject: Any?
        val args: Array<Any?>
        var result: Any?
        var throwable: Throwable?
        var extra: Any?
    }

    interface Callback {
        fun before(param: Param)

        fun after(param: Param)
    }

    class Handle internal constructor(
        private val key: Key,
        private val entry: Entry,
    ) {
        val isActive: Boolean get() = registry[key]?.contains(entry) ?: false

        fun unhook() {
            registry[key]?.remove(entry)
        }
    }

    fun hook(member: Member, priority: Int, callback: Callback): Handle {
        if (member !is Executable) {
            throw IllegalArgumentException("only methods and constructors can be hooked: $member")
        }

        val key = Key(member, priority)
        val holder = registry.computeIfAbsent(key) { Holder() }
        val entry = Entry(callback)

        synchronized(holder) {
            if (!holder.contains(entry)) {
                holder.add(entry)
                if (!holder.hooked) {
                    install(key, member)
                    holder.hooked = true
                }
            }
        }

        return Handle(key, entry)
    }

    internal class Entry(val callback: Callback)

    internal class Key(val member: Member, val priority: Int) {
        override fun equals(other: Any?): Boolean =
            other is Key && other.member == member && other.priority == priority

        override fun hashCode(): Int = member.hashCode() * 31 + priority
    }

    private class Holder {
        @Volatile
        private var entries: List<Entry> = emptyList()

        var hooked = false

        fun add(entry: Entry) {
            entries = entries + entry
        }

        fun remove(entry: Entry) {
            entries = entries.filter { it !== entry }
        }

        fun contains(entry: Entry): Boolean = entries.any { it === entry }

        fun snapshot(): List<Entry> = entries
    }

    private class InvocationParam(
        override val member: Member,
        override val thisObject: Any?,
        override val args: Array<Any?>,
    ) : Param {
        var handled = false
            private set

        // Two separate backing fields: if each setter wrote through the other property, assigning
        // either one recursed forever and the first hooked call blew the 8MB stack in WeChat.
        private var outcomeResult: Any? = null
        private var outcomeThrowable: Throwable? = null

        override var result: Any?
            get() = outcomeResult
            set(value) {
                outcomeResult = value
                outcomeThrowable = null
                handled = true
            }

        override var throwable: Throwable?
            get() = outcomeThrowable
            set(value) {
                outcomeThrowable = value
                outcomeResult = null
                handled = true
            }

        override var extra: Any? = null

        fun adopt(result: Any?, throwable: Throwable?) {
            outcomeResult = result
            outcomeThrowable = throwable
            handled = false
        }
    }

    private fun install(key: Key, executable: Executable) {
        module.hook(executable)
            .setPriority(key.priority)
            .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH)
            .intercept(Hooker { chain -> dispatch(key, chain) })
    }

    private fun dispatch(key: Key, chain: XposedInterface.Chain): Any? {
        val entries = registry[key]?.snapshot().orEmpty()
        if (entries.isEmpty()) return chain.proceed(chainArgs(chain))

        // One shared array: rewriting args[0] is how the SQL surfaces work, and every later
        // callback must observe the earlier callback's rewrite.
        val args = chainArgs(chain)
        val param = InvocationParam(key.member, chain.thisObject, args)
        var result: Any? = null
        var throwable: Throwable? = null
        var ranBefore = 0

        for (entry in entries) {
            ranBefore++
            try {
                entry.callback.before(param)
            } catch (error: Throwable) {
                Logger.e(TAG, "before callback threw for ${key.member}", error)
            }
            if (param.handled) {
                result = param.result
                throwable = param.throwable
                break
            }
        }

        if (!param.handled) {
            try {
                result = chain.proceed(args)
            } catch (error: Throwable) {
                throwable = error
            }
        }

        for (index in ranBefore - 1 downTo 0) {
            param.adopt(result, throwable)
            try {
                entries[index].callback.after(param)
            } catch (error: Throwable) {
                Logger.e(TAG, "after callback threw for ${key.member}", error)
            }
            result = param.result
            throwable = param.throwable
        }

        throwable?.let { throw it }
        return result
    }

    private fun chainArgs(chain: XposedInterface.Chain): Array<Any?> = chain.args.toTypedArray()
}
