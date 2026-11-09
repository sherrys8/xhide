package dev.sherry.xhide.core

import android.os.Handler
import android.os.Looper
import dev.sherrys8.reflekt.utils.ReflectionClassLoader
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method

val hostClassLoader: ClassLoader
    get() = checkNotNull(ReflectionClassLoader.value) { "host class loader is not bound yet" }

val ClassData.clazz: Class<*>
    get() = getInstance(hostClassLoader)

val MethodData.method: Method
    get() = getMethodInstance(hostClassLoader)

val MethodData.constructor: Constructor<*>
    get() = getConstructorInstance(hostClassLoader)

val FieldData.field: Field
    get() = getFieldInstance(hostClassLoader)

/**
 * DexKit keeps the whole DEX index in native memory, so the bridge is closed after an idle period
 * instead of living for the whole WeChat process. Results must be consumed inside [withDexKit]:
 * some of them hold on to the bridge for follow-up queries.
 */
object Dex {

    private const val IDLE_CLOSE_DELAY_MS = 30_000L
    private const val TAG = "Dex"

    private val lock = Any()
    private val idleHandler = Handler(Looper.getMainLooper())

    private var bridge: DexKitBridge? = null
    private var leases = 0

    private val idleClose = Runnable {
        synchronized(lock) {
            if (leases != 0) return@synchronized
            val idle = bridge
            bridge = null
            idle?.let {
                Logger.d(TAG, "idle timeout reached, closing DexKit")
                runCatching { it.close() }
            }
        }
    }

    private fun acquire(): DexKitBridge = synchronized(lock) {
        idleHandler.removeCallbacks(idleClose)
        val current = bridge
        if (current != null && current.isValid) {
            current
        } else {
            // NPatch-style repackaging exposes a loader-only outer APK through sourceDir, so the
            // bridge has to enumerate dex through the class loader rather than the APK path.
            DexKitBridge.create(hostClassLoader, true).also { bridge = it }
        }.also { leases++ }
    }

    private fun release() = synchronized(lock) {
        check(leases > 0) { "DexKit lease released without a matching acquire" }
        leases--
        if (leases == 0) {
            idleHandler.postDelayed(idleClose, IDLE_CLOSE_DELAY_MS)
        }
    }

    fun <T> use(block: (DexKitBridge) -> T): T {
        val dexKit = acquire()
        try {
            return block(dexKit)
        } finally {
            release()
        }
    }
}
