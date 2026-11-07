package dev.sherry.xhide.core

import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.FindField
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import kotlin.properties.PropertyDelegateProvider
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

enum class DexStatus { PENDING, SUCCESS, EXPECTED_FAILURE, UNEXPECTED_FAILURE }

data class DexDiagnostic(val status: DexStatus, val descriptor: String? = null, val message: String? = null)

/** Anything that owns Dex delegates: a host service bridge or a user-facing feature. */
interface DexOwner {
    val ownerName: String
    val processes: Set<ProcessKind>
    val dexDelegates: MutableList<BaseDexDelegate>

    fun registerDexDelegate(delegate: BaseDexDelegate) {
        dexDelegates += delegate
    }

    fun appliesToCurrentProcess(): Boolean = ProcessType.currentKind in processes
}

/**
 * A Dex-resolved host member with a stable build-time key: the property name. Cache entries and
 * diagnostics are both addressed by it, so it must never be derived from a runtime class name.
 */
sealed class BaseDexDelegate protected constructor(internal val key: String) {
    internal lateinit var owner: DexOwner

    var diagnostic = DexDiagnostic(DexStatus.PENDING)
        internal set

    val isResolved: Boolean get() = diagnostic.status == DexStatus.SUCCESS

    val isStrictFailure: Boolean
        get() = diagnostic.status == DexStatus.UNEXPECTED_FAILURE

    internal abstract val cacheKey: String
    internal abstract fun resolve(bridge: DexKitBridge): String?
    internal abstract fun restore(descriptor: String)

    protected fun recordSuccess(descriptor: String) {
        diagnostic = DexDiagnostic(DexStatus.SUCCESS, descriptor)
    }

    protected fun recordFailure(allowFailure: Boolean, message: String) {
        diagnostic = DexDiagnostic(
            if (allowFailure) DexStatus.EXPECTED_FAILURE else DexStatus.UNEXPECTED_FAILURE,
            message = message,
        )
    }

    protected fun unresolved(what: String): Nothing {
        Logger.w(owner.ownerName, "dex delegate $key accessed while unresolved: ${diagnostic.message}")
        throw IllegalStateException("Dex delegate $key (${what}) is not resolved: ${diagnostic.message}")
    }
}

class DexClassDelegate internal constructor(
    key: String,
    private val allowMultiple: Boolean,
    private val allowFailure: Boolean,
    private val multipleIndex: Int,
    private val block: FindClass.() -> Unit,
) : BaseDexDelegate(key), ReadOnlyProperty<DexOwner, DexClassDelegate> {

    private var cached: Class<*>? = null

    val name: String
        get() = descriptorOrNull() ?: unresolved("class")

    val clazz: Class<*>
        get() = cached ?: hostClassLoader.loadClass(name).also { cached = it }

    override val cacheKey: String get() = key

    override fun resolve(bridge: DexKitBridge): String? {
        val results = bridge.findClass(block)
        return when {
            results.isEmpty() -> {
                recordFailure(allowFailure, "no class matched")
                null
            }

            results.size > 1 && !allowMultiple -> {
                recordFailure(false, "Multiple classes found: ${results.joinToString(",") { it.name }}")
                null
            }

            else -> results.getOrElse(multipleIndex) { results.first() }.name.also { recordSuccess(it) }
        }
    }

    override fun restore(descriptor: String) {
        cached = null
        recordSuccess(descriptor)
    }

    private fun descriptorOrNull(): String? = diagnostic.descriptor

    override fun getValue(thisRef: DexOwner, property: KProperty<*>): DexClassDelegate = this
}

class DexMethodDelegate internal constructor(
    key: String,
    private val allowMultiple: Boolean,
    private val allowFailure: Boolean,
    private val resultIndex: Int,
    private val block: FindMethod.() -> Unit,
) : BaseDexDelegate(key), ReadOnlyProperty<DexOwner, DexMethodDelegate> {

    private var descriptor: DexMethodDescriptor? = null

    val method: Method
        get() = descriptor?.getMethodInstance(hostClassLoader) ?: unresolved("method")

    val declaredClassName: String get() = descriptor?.declaringClassName ?: unresolved("method")

    override val cacheKey: String get() = key

    override fun resolve(bridge: DexKitBridge): String? {
        val results = bridge.findMethod(block)
        return when {
            results.isEmpty() -> {
                recordFailure(allowFailure, "no method matched")
                null
            }

            results.size > 1 && !allowMultiple -> {
                recordFailure(false, "Multiple methods found: ${results.joinToString(",") { "${it.className}::${it.methodName}" }}")
                null
            }

            else -> results.getOrElse(resultIndex) { results.first() }.descriptor().also {
                descriptor = DexMethodDescriptor(it)
                recordSuccess(it)
            }
        }
    }

    override fun restore(descriptor: String) {
        this.descriptor = DexMethodDescriptor(descriptor)
        recordSuccess(descriptor)
    }

    override fun getValue(thisRef: DexOwner, property: KProperty<*>): DexMethodDelegate = this
}

class DexConstructorDelegate internal constructor(
    key: String,
    private val allowMultiple: Boolean,
    private val throwOnFailure: Boolean,
    private val resultIndex: Int,
    private val block: FindMethod.() -> Unit,
) : BaseDexDelegate(key), ReadOnlyProperty<DexOwner, DexConstructorDelegate> {

    private var descriptor: DexMethodDescriptor? = null

    val constructor: Constructor<*>
        get() = descriptor?.getConstructorInstance(hostClassLoader) ?: unresolved("constructor")

    val isPlaceholder: Boolean get() = !isResolved

    override val cacheKey: String get() = key

    override fun resolve(bridge: DexKitBridge): String? {
        val results = bridge.findMethod(block)
        return when {
            results.isEmpty() -> {
                recordFailure(!throwOnFailure, "no constructor matched")
                null
            }

            results.size > 1 && !allowMultiple -> {
                recordFailure(false, "Multiple constructors found: ${results.joinToString(",") { it.className }}")
                null
            }

            else -> results.getOrElse(resultIndex) { results.first() }
                .let { DexMethodDescriptor(it.className, "<init>", it.methodSign).toString() }
                .also {
                    descriptor = DexMethodDescriptor(it)
                    recordSuccess(it)
                }
        }
    }

    override fun restore(descriptor: String) {
        this.descriptor = DexMethodDescriptor(descriptor)
        recordSuccess(descriptor)
    }

    override fun getValue(thisRef: DexOwner, property: KProperty<*>): DexConstructorDelegate = this
}

class DexFieldDelegate internal constructor(
    key: String,
    private val allowMultiple: Boolean,
    private val allowFailure: Boolean,
    private val resultIndex: Int,
    private val block: FindField.() -> Unit,
) : BaseDexDelegate(key), ReadOnlyProperty<DexOwner, DexFieldDelegate> {

    private var className: String? = null
    private var fieldName: String? = null

    val field: Field
        get() {
            val owner = className ?: unresolved("field")
            val member = fieldName ?: unresolved("field")
            return findFieldInHierarchy(hostClassLoader.loadClass(owner), member)
                ?: unresolved("field $owner::$member")
        }

    override val cacheKey: String get() = key

    override fun resolve(bridge: DexKitBridge): String? {
        val results = bridge.findField(block)
        return when {
            results.isEmpty() -> {
                recordFailure(allowFailure, "no field matched")
                null
            }

            results.size > 1 && !allowMultiple -> {
                recordFailure(false, "Multiple fields found: ${results.joinToString(",") { "${it.className}::${it.fieldName}" }}")
                null
            }

            else -> results.getOrElse(resultIndex) { results.first() }
                .let { "${it.className}::${it.fieldName}" }
                .also {
                    className = it.substringBefore("::")
                    fieldName = it.substringAfter("::")
                    recordSuccess(it)
                }
        }
    }

    override fun restore(descriptor: String) {
        className = descriptor.substringBefore("::")
        fieldName = descriptor.substringAfter("::")
        recordSuccess(descriptor)
    }

    override fun getValue(thisRef: DexOwner, property: KProperty<*>): DexFieldDelegate = this
}

private fun MethodData.descriptor(): String =
    DexMethodDescriptor(className, methodName, methodSign).toString()

private fun findFieldInHierarchy(start: Class<*>, name: String): Field? =
    generateSequence(start) { it.superclass }.firstNotNullOfOrNull { parent ->
        runCatching { parent.getDeclaredField(name) }.getOrNull()
    }

fun dexClass(
    allowMultiple: Boolean = false,
    allowFailure: Boolean = false,
    multipleIndex: Int = 0,
    block: FindClass.() -> Unit,
): PropertyDelegateProvider<DexOwner, ReadOnlyProperty<DexOwner, DexClassDelegate>> =
    PropertyDelegateProvider { owner, property ->
        DexClassDelegate(property.name, allowMultiple, allowFailure, multipleIndex, block)
            .also { delegate -> delegate.owner = owner; owner.registerDexDelegate(delegate) }
    }

fun dexMethod(
    allowMultiple: Boolean = false,
    allowFailure: Boolean = false,
    resultIndex: Int = 0,
    block: FindMethod.() -> Unit,
): PropertyDelegateProvider<DexOwner, ReadOnlyProperty<DexOwner, DexMethodDelegate>> =
    PropertyDelegateProvider { owner, property ->
        DexMethodDelegate(property.name, allowMultiple, allowFailure, resultIndex, block)
            .also { delegate -> delegate.owner = owner; owner.registerDexDelegate(delegate) }
    }

fun dexConstructor(
    allowMultiple: Boolean = false,
    throwOnFailure: Boolean = true,
    resultIndex: Int = 0,
    block: FindMethod.() -> Unit,
): PropertyDelegateProvider<DexOwner, ReadOnlyProperty<DexOwner, DexConstructorDelegate>> =
    PropertyDelegateProvider { owner, property ->
        DexConstructorDelegate(property.name, allowMultiple, throwOnFailure, resultIndex, block)
            .also { delegate -> delegate.owner = owner; owner.registerDexDelegate(delegate) }
    }

fun dexField(
    allowMultiple: Boolean = false,
    allowFailure: Boolean = false,
    resultIndex: Int = 0,
    block: FindField.() -> Unit,
): PropertyDelegateProvider<DexOwner, ReadOnlyProperty<DexOwner, DexFieldDelegate>> =
    PropertyDelegateProvider { owner, property ->
        DexFieldDelegate(property.name, allowMultiple, allowFailure, resultIndex, block)
            .also { delegate -> delegate.owner = owner; owner.registerDexDelegate(delegate) }
    }
