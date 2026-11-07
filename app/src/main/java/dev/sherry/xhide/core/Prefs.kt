package dev.sherry.xhide.core

import com.tencent.mmkv.MMKV
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * The store lives under WeChat's own filesDir, so WeChat's main process and :push share it through
 * MMKV's multi-process mode. The module's own process cannot read it and must not try.
 */
object Prefs {

    const val NAME = "xhide_prefs"

    private val store: MMKV by lazy { MMKV.mmkvWithID(NAME, MMKV.MULTI_PROCESS_MODE) }

    fun getBool(key: String, default: Boolean = false): Boolean = store.getBoolean(key, default)

    fun putBool(key: String, value: Boolean) {
        store.putBoolean(key, value)
    }

    fun getInt(key: String, default: Int = 0): Int = store.getInt(key, default)

    fun putInt(key: String, value: Int) {
        store.putInt(key, value)
    }

    fun getLong(key: String, default: Long = 0L): Long = store.getLong(key, default)

    fun putLong(key: String, value: Long) {
        store.putLong(key, value)
    }

    fun getString(key: String, default: String = ""): String = store.getString(key, default) ?: default

    fun putString(key: String, value: String) {
        store.putString(key, value)
    }

    fun getStringSet(key: String, default: Set<String> = emptySet()): Set<String> =
        store.getStringSet(key, default) ?: default

    fun putStringSet(key: String, value: Set<String>) {
        store.putStringSet(key, value)
    }

    fun contains(key: String): Boolean = store.contains(key)

    fun remove(key: String) {
        store.removeValueForKey(key)
    }

    fun prefOption(key: String, default: Boolean): ReadWriteProperty<Any?, Boolean> =
        object : ReadWriteProperty<Any?, Boolean> {
            override fun getValue(thisRef: Any?, property: KProperty<*>): Boolean = getBool(key, default)

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) = putBool(key, value)
        }

    fun prefOption(key: String, default: Int): ReadWriteProperty<Any?, Int> =
        object : ReadWriteProperty<Any?, Int> {
            override fun getValue(thisRef: Any?, property: KProperty<*>): Int = getInt(key, default)

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) = putInt(key, value)
        }

    fun prefOption(key: String, default: Long): ReadWriteProperty<Any?, Long> =
        object : ReadWriteProperty<Any?, Long> {
            override fun getValue(thisRef: Any?, property: KProperty<*>): Long = getLong(key, default)

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: Long) = putLong(key, value)
        }

    fun prefOption(key: String, default: String): ReadWriteProperty<Any?, String> =
        object : ReadWriteProperty<Any?, String> {
            override fun getValue(thisRef: Any?, property: KProperty<*>): String = getString(key, default)

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) = putString(key, value)
        }

    fun prefOption(key: String, default: Set<String>): ReadWriteProperty<Any?, Set<String>> =
        object : ReadWriteProperty<Any?, Set<String>> {
            override fun getValue(thisRef: Any?, property: KProperty<*>): Set<String> = getStringSet(key, default)

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: Set<String>) =
                putStringSet(key, value)
        }
}
