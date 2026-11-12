package dev.sherry.xhide.host

import android.app.Activity
import android.content.Context
import androidx.annotation.Keep
import com.android.dx.stock.ProxyBuilder
import com.tencent.mm.plugin.setting.ui.setting_new.base.BaseSettingPrefUI
import com.tencent.mm.plugin.setting.ui.setting_new.base.BaseSettingUI
import com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingAdditionHeaderSearch
import com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupAccountInfo
import com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupMain
import com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupPersonalInfo
import dev.sherrys8.reflekt.reflekt
import dev.sherrys8.reflekt.utils.createInstance
import dev.sherry.xhide.R
import dev.sherry.xhide.boot.HybridClassLoader
import dev.sherry.xhide.boot.SettingsEntryPoint
import dev.sherry.xhide.core.HookHandle
import dev.sherry.xhide.core.HostInfo
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Prefs
import dev.sherry.xhide.core.Service
import dev.sherry.xhide.core.dexClass
import dev.sherry.xhide.core.dexMethod
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.core.hookBefore
import org.luckypray.dexkit.query.enums.StringMatchType
import java.io.File
import java.lang.reflect.Field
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
 * The row materializes by rewriting SettingGroupPersonalInfo's location so the personal-info group
 * sits behind it — a declared frontItem on our own row is not enough, because the host's assembly
 * only places an external row where a real group's location points at it (dropping the rewrite in
 * 55fade8 made the row disappear even though the provider map still contained it).
 *
 * The rewrite must splice rather than overwrite, because WcS's 设置模块入口 writes the same slot:
 * its hookBefore replaces PersonalInfo's location with "in front of the WcS row". This module hooks
 * the same method with an after — after-hooks observe the final before-phase result, so it sees
 * WcS's row when WcS is on and the host's natural anchor when it is off, re-anchors our row to
 * that, and points PersonalInfo at ours: search → WcS row → xhide row → PersonalInfo. Both rows
 * survive in one chain, whoever registers first.
 *
 * Titles are answered through negative resource ids intercepted in getString, because the host only
 * ever asks for a text by id and 0x69 ids are not in its table.
 *
 * Every delegate here is allowFailure: the modern settings page is a compatibility path, and a host
 * without it should show no row instead of losing the module — the entry still works through the
 * typed command and the module app.
 */
object SettingsPage : Service() {

    private const val TAG = "SettingsPage"

    private const val ENTRY_KEY = "xhide_settings_entry"

    /** Storage key of the 设置页开关. Its default is on: the row ships visible. */
    private const val SETTINGS_PAGE_ENTRY_KEY = "hide_settings_page_entry"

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

    // Not -2000: WcS's 设置模块入口 allocates from exactly that base, and when both modules hook
    // getString the earlier one in the LSPosed chain answers the other's ids — the xhide row
    // rendered with the WcS title. Stay far below every plausible WcS allocation run.
    private var nextResId = -20000

    private lateinit var nameOfPageGroupItemClass: String
    private lateinit var nameOfLevel: String
    private lateinit var nameOfClick: String
    private lateinit var nameOfKey: String
    private lateinit var nameOfSettingLocation: String
    private lateinit var nameOfNameResId: String
    private lateinit var nameOfGroupNameResId: String

    private lateinit var entryClass: Class<*>

    private var spliceEnterDiagnosed = false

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
     * What our row declares as its frontItem. Updated by the PersonalInfo splice below every time
     * the page is assembled, so it always trails whatever currently owns that slot (the host's
     * natural anchor, or the WcS row when that module's entry is on).
     */
    @Volatile
    private var rowFrontItem: Class<*> = SettingGroupPersonalInfo::class.java

    /** The SettingLocation field carrying frontItem, resolved once from a probe instance. */
    private var locationFrontField: Field? = null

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
        resolveLocationFrontField()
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
                    rowFrontItem,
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

        // The splice: after every before-hook (WcS's overwrite included) has had its say, re-anchor
        // our row to whatever PersonalInfo currently points at, then claim that slot for ourselves.
        // Gated by the 设置页开关: off leaves whatever the host (or WcS) wrote untouched.
        SettingGroupPersonalInfo::class.java.reflekt()
            .firstMethod { returnType = classSettingLocation.clazz }
            .self.hookAfter {
                // 一次性诊断：与 xfhide 拼接钩做 A/B（xfhide 同位置 hook 从不触发，怀疑时序/加载器差异）。
                if (!spliceEnterDiagnosed) {
                    spliceEnterDiagnosed = true
                    Logger.i(TAG, "splice-enter: result=${result?.javaClass?.name} frontField=${locationFrontField?.name} entryOn=$settingsPageEntryOn")
                }
                if (!settingsPageEntryOn) return@hookAfter
                val location = result ?: return@hookAfter
                val front = locationFrontField?.get(location) as? Class<*> ?: return@hookAfter
                // Already spliced (a re-entrant assembly): leave it alone.
                if (front == entryClass) return@hookAfter
                rowFrontItem = front
                result = locationClass.createInstance(SettingGroupMain::class.java, entryClass)
            }
    }

    /** Read inside every assembly hook, so flipping 设置页开关 applies on the next page build. */
    private val settingsPageEntryOn: Boolean
        get() = Prefs.getBool(SETTINGS_PAGE_ENTRY_KEY, true)

    /**
     * SettingLocation's two fields are both Class-typed and obfuscated; they are separated by
     * building one probe instance with a known-argument-order constructor call — the same
     * (parentGroup, frontItem) order the working builds pass to createInstance.
     */
    private fun resolveLocationFrontField() {
        val probe = locationClass.createInstance(
            SettingGroupMain::class.java,
            SettingAdditionHeaderSearch::class.java,
        )
        classSettingLocation.clazz.declaredFields.forEach { field ->
            if (field.type != Class::class.java) return@forEach
            field.isAccessible = true
            when (field.get(probe)) {
                SettingAdditionHeaderSearch::class.java -> locationFrontField = field
            }
        }
        if (locationFrontField == null) {
            Logger.w(TAG, "SettingLocation front field not found; the settings row may not be placed")
        }
    }

    private fun registerWithHost() {
        classSettingItemClassesProvider.reflekt().firstMethod().self.hookAfter {
            // The 设置页开关 decides per assembly: off leaves the host's own map untouched, and the
            // row is simply absent the next time the page is built.
            if (!settingsPageEntryOn) return@hookAfter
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
                if (settingsPageEntryOn) components.add(entryClass)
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
