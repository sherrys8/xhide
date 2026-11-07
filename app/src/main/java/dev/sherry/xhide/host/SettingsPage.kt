package dev.sherry.xhide.host

import android.app.Activity
import android.content.Context
import androidx.annotation.Keep
import com.android.dx.stock.ProxyBuilder
import com.tencent.mm.plugin.setting.ui.setting_new.base.BaseSettingPrefUI
import com.tencent.mm.plugin.setting.ui.setting_new.base.BaseSettingUI
import com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupAccountInfo
import com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupMain
import com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupPersonalInfo
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.createInstance
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.HybridClassLoader
import dev.sherry.xhide.boot.SettingsEntryPoint
import dev.sherry.xhide.core.HookHandle
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Service
import dev.sherry.xhide.core.dexClass
import dev.sherry.xhide.core.dexMethod
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.core.hookBefore
import org.luckypray.dexkit.query.enums.StringMatchType
import java.io.File
import java.lang.reflect.InvocationHandler
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * The xhide row inside WeChat's own 设置 page.
 *
 * That page is assembled from UIComponent classes a provider hands out, so a row cannot be added by
 * inflating a view — the module has to contribute a generated subclass of the host's BaseSettingItem
 * and let WeChat instantiate it. The host then asks that subclass for its key, title, level and
 * position, all through obfuscated method names, which is why every name below is derived at runtime
 * from SettingGroupAccountInfo rather than written down.
 *
 * Titles are answered through negative resource ids intercepted in getString, because the host only
 * ever asks for a text by id and 0x69 ids are not in its table.
 *
 * The row anchors itself in front of the personal-info group by declaration only. Rewriting
 * SettingGroupPersonalInfo's own location instead — the trick this used to ship with — is a single
 * overwrite slot, and WcS's 设置模块入口 claims exactly the same slot (parentGroup=SettingGroupMain,
 * frontItem=SettingAdditionHeaderSearch + the same PersonalInfo rewrite). With both modules enabled
 * the later hook won and the other row vanished, so the anchor moved here and the shared slot was
 * left to WcS.
 *
 * Every delegate here is allowFailure: the modern settings page is a compatibility path, and a host
 * without it should show no row instead of losing the module — the entry still works through the
 * typed command and the module app.
 */
object SettingsPage : Service() {

    private const val TAG = "SettingsPage"

    private const val ENTRY_KEY = "xhide_settings_entry"

    override val ownerName: String get() = TAG

    private val classSettingItemClassesProvider by dexClass(allowFailure = true) {
        matcher {
            usingEqStrings("Repairer_Setting")

            superClass {
                usingEqStrings("type")
            }
        }
    }

    private val classBaseSettingItem by dexClass(allowFailure = true) {
        matcher {
            usingEqStrings("", "activity", "context", "intent")

            addMethod {
                name = "<init>"
                paramTypes("androidx.appcompat.app.AppCompatActivity")
            }

            addInterface {
                className("com.tencent.mm.plugin.newtips.model", StringMatchType.StartsWith)
            }
        }
    }

    private val classSettingLocation by dexClass(allowFailure = true) {
        matcher {
            usingEqStrings("SettingLocation(parentGroup=", ", frontItem=")
        }
    }

    private val methodAccountInfoGetStringId by dexMethod(allowFailure = true) {
        matcher {
            declaredClass = "com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupAccountInfo"
            usingEqStrings("SettingGroup_Main_AccountInfo")
            returnType = "java.lang.String"
        }
    }

    private val methodAccountInfoReturns1 by dexMethod(allowFailure = true) {
        matcher {
            declaredClass = "com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupAccountInfo"
            usingNumbers(1)
            returnType = "int"
        }
    }

    private val methodPersonalInfoGetGroupNameResId by dexMethod(allowFailure = true) {
        matcher {
            declaredClass = "com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupPersonalInfo"
            returnType = "java.lang.Integer"
        }
    }

    private val methodResourceHelperGetStringById by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.ResourceHelper", "get string, resId %d, but context is null")
        }
    }

    /** Isolates our generated proxy from the host's own cached proxy classes. */
    @Keep
    interface Marker

    private val stringsByResId = ConcurrentHashMap<Int, String>()

    private var nextResId = -2000

    private lateinit var nameOfPageGroupItemClass: String
    private lateinit var nameOfLevel: String
    private lateinit var nameOfClick: String
    private lateinit var nameOfKey: String
    private lateinit var nameOfSettingLocation: String
    private lateinit var nameOfNameResId: String
    private lateinit var nameOfGroupNameResId: String

    private lateinit var entryClass: Class<*>

    /**
     * `createInstance` needs a `Class<T>` with T : Any, and the delegate's `clazz` is a declared
     * star projection, so the one constructor we call has to go through a typed handle.
     */
    private val locationClass: Class<Any>
        @Suppress("UNCHECKED_CAST")
        get() = classSettingLocation.clazz as Class<Any>

    private var contextGetString: HookHandle? = null
    private var resourceHelperGetString: HookHandle? = null

    /**
     * The settings page nests (设置 → 通用), so the component-import callback fires once per level.
     * The global getString hook must go on for the first level and come off with the last, and a
     * weak set keeps an unpaired destroy or a leaked page from wedging that count.
     */
    private val aliveSettingsUis: MutableSet<Any> = Collections.newSetFromMap(WeakHashMap<Any, Boolean>())

    override fun install() {
        val missing = listOf(
            classBaseSettingItem,
            classSettingLocation,
            classSettingItemClassesProvider,
            methodAccountInfoGetStringId,
            methodAccountInfoReturns1,
            methodPersonalInfoGetGroupNameResId,
        ).filterNot { it.isResolved }

        if (missing.isNotEmpty()) {
            Logger.w(TAG, "settings page entry unavailable: ${missing.joinToString { it.key }}")
            return
        }

        resolveNames()
        buildEntryClass(
            title = HostInfo.application.getString(R.string.settings_entry_row),
            group = HostInfo.application.getString(R.string.settings_entry_group),
        )
        registerWithHost()
        Logger.i(TAG, "settings page entry installed")
    }

    private fun resolveNames() {
        SettingGroupAccountInfo::class.java.declaredMethods.run {
            nameOfPageGroupItemClass = first { it.returnType == Class::class.java }.name
            nameOfLevel = methodAccountInfoReturns1.method.name
            nameOfClick = first { it.parameterCount == 3 }.name
            nameOfKey = methodAccountInfoGetStringId.method.name
            nameOfSettingLocation = last { it.returnType == classSettingLocation.clazz }.name
            nameOfNameResId = last {
                it.returnType == Int::class.javaPrimitiveType && it.name != nameOfLevel
            }.name
            nameOfGroupNameResId = methodPersonalInfoGetGroupNameResId.method.name
        }

        // Everything above was matched by signature rather than by name, so the names have to be
        // readable from the field log to be checkable at all.
        Logger.d(
            TAG,
            "resolved names: page=$nameOfPageGroupItemClass level=$nameOfLevel click=$nameOfClick " +
                    "key=$nameOfKey location=$nameOfSettingLocation name=$nameOfNameResId group=$nameOfGroupNameResId",
        )
    }

    private fun allocate(value: String): Int {
        val id = nextResId--
        stringsByResId[id] = value
        return id
    }

    private fun buildEntryClass(title: String, group: String) {
        val titleResId = allocate(title)
        val groupResId = allocate(group)

        val handler = InvocationHandler { proxy, method, args ->
            when (method.name) {
                nameOfPageGroupItemClass -> SettingGroupMain::class.java
                nameOfLevel -> 1
                nameOfClick -> SettingsEntryPoint.showSettings(args?.get(0) as Activity)
                nameOfKey -> ENTRY_KEY
                nameOfSettingLocation -> locationClass.createInstance(
                    SettingGroupMain::class.java,
                    SettingGroupPersonalInfo::class.java,
                )

                nameOfNameResId -> titleResId
                nameOfGroupNameResId -> groupResId
                else -> ProxyBuilder.callSuper(proxy, method, *args!!)
            }
        }

        entryClass = ProxyBuilder.forClass(classBaseSettingItem.clazz)
            .dexCache(File(HostInfo.application.codeCacheDir, "xhide_proxy_classes").apply { mkdirs() })
            .parentClassLoader(HybridClassLoader)
            .constructorArgTypes(
                Class.forName("androidx.appcompat.app.AppCompatActivity", false, HybridClassLoader),
            )
            .implementing(Marker::class.java)
            .handler(handler)
            .buildProxyClass()
            .also { generated ->
                // buildProxyClass does not attach the handler to instances the way build() does.
                generated.reflekt().firstConstructor().self.hookAfter {
                    ProxyBuilder.setInvocationHandler(thisObject, handler)
                }
            }
    }

    private fun registerWithHost() {
        classSettingItemClassesProvider.reflekt().firstMethod().self.hookAfter {
            val original = result as? Map<Any, Any> ?: return@hookAfter
            val updated = original.toMutableMap()
            val page = SettingGroupMain::class.java
            @Suppress("UNCHECKED_CAST")
            val existing = updated[page] as? Collection<Any>
            updated[page] = if (existing == null) {
                linkedSetOf<Any>(entryClass)
            } else {
                LinkedHashSet(existing).apply { add(entryClass) }
            }
            result = updated
        }

        BaseSettingPrefUI::class.java.reflekt()
            .firstMethod { name = "superImportUIComponents" }
            .self.hookAfter {
                val ui = thisObject ?: return@hookAfter
                if (!isSettingsPage(ui)) return@hookAfter

                @Suppress("UNCHECKED_CAST")
                val components = args[0] as? HashSet<Class<*>> ?: return@hookAfter
                components.add(entryClass)
                onSettingsPageEntered(ui)
            }

        BaseSettingUI::class.java.reflekt()
            .firstMethod { name = "onDestroy" }
            .self.hookAfter {
                val ui = thisObject ?: return@hookAfter
                if (!isSettingsPage(ui)) return@hookAfter
                onSettingsPageLeft(ui)
            }
    }

    private fun isSettingsPage(ui: Any): Boolean {
        val name = ui.javaClass.name
        return name.endsWith("MainSettingsUI") || name.endsWith("CommonSettingsUI")
    }

    private fun onSettingsPageEntered(ui: Any) {
        synchronized(aliveSettingsUis) {
            if (!aliveSettingsUis.add(ui)) return
            if (aliveSettingsUis.size != 1) return
            if (contextGetString != null || resourceHelperGetString != null) return

            contextGetString = Context::class.reflekt()
                .firstMethod { name = "getString"; parameters(Int::class) }
                .self.hookBefore {
                    stringsByResId[args[0] as Int]?.let { text -> result = text }
                }

            if (methodResourceHelperGetStringById.isResolved) {
                resourceHelperGetString = methodResourceHelperGetStringById.method.hookBefore {
                    stringsByResId[args[1] as Int]?.let { text -> result = text }
                }
            }
        }
    }

    private fun onSettingsPageLeft(ui: Any) {
        synchronized(aliveSettingsUis) {
            aliveSettingsUis.remove(ui)
            if (aliveSettingsUis.isNotEmpty()) return

            contextGetString?.unhook()
            contextGetString = null
            resourceHelperGetString?.unhook()
            resourceHelperGetString = null
        }
    }
}
