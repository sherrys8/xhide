package dev.sherry.xhide.core

import android.os.Environment
import dev.sherry.xhide.BuildConfig
import java.io.File
import java.nio.file.Path
import kotlin.io.path.div
import kotlin.io.path.pathString

object Paths {

    val moduleData: Path by lazy {
        dir(
            Environment.getExternalStorageDirectory().toPath() / "Android" / "data" /
                // The first log line can be emitted before the host Application is bound.
                runCatching { HostInfo.packageName }.getOrDefault(HostPackage) / BuildConfig.TAG
        )
    }

    val logs: Path by lazy { dir(moduleData / "logs") }

    val dexCache: Path by lazy { dir(moduleData / "dex_cache") }

    private fun dir(path: Path): Path = path.also { runCatching { File(it.pathString).mkdirs() } }
}
