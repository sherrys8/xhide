package dev.sherry.xhide.core

import java.lang.reflect.Member
import dev.sherry.xhide.boot.HookBridge

typealias HookParam = HookBridge.Param
typealias HookHandle = HookBridge.Handle
typealias HookAction = HookParam.() -> Unit

const val DEFAULT_PRIORITY = 50

fun Member.hookBefore(priority: Int = DEFAULT_PRIORITY, action: HookAction): HookHandle =
    HookBridge.hook(
        this,
        object : HookBridge.Callback {
            override fun before(param: HookParam) = param.action()

            override fun after(param: HookParam) = Unit
        },
        priority,
    )

fun Member.hookAfter(priority: Int = DEFAULT_PRIORITY, action: HookAction): HookHandle =
    HookBridge.hook(
        this,
        object : HookBridge.Callback {
            override fun before(param: HookParam) = Unit

            override fun after(param: HookParam) = param.action()
        },
        priority,
    )
