package dev.sherry.xhide.core

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process

enum class ProcessKind { MAIN, PUSH, OTHERS }

object ProcessType {

    val isInMain: Boolean get() = currentKind == ProcessKind.MAIN

    val isInPush: Boolean get() = currentKind == ProcessKind.PUSH

    val currentName: String by lazy {
        var attempt = 0
        while (attempt < 3) {
            runCatching { resolveName() }.getOrNull()?.let { return@lazy it }
            attempt++
        }
        "unknown"
    }

    val currentKind: ProcessKind by lazy {
        val name = currentName
        if (!name.contains(":")) {
            ProcessKind.MAIN
        } else {
            when (name.substringAfterLast(":")) {
                "push" -> ProcessKind.PUSH
                else -> ProcessKind.OTHERS
            }
        }
    }

    private fun resolveName(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return Application.getProcessName()
        }
        val manager = HostInfo.application.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val pid = Process.myPid()
        return manager?.runningAppProcesses?.firstOrNull { it?.pid == pid }?.processName
    }
}
