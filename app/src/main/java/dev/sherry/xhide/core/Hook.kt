package dev.sherry.xhide.core

import java.lang.reflect.Member
import dev.sherry.xhide.core.Hooks

typealias HookParam = Hooks.Param
typealias HookHandle = Hooks.Handle
typealias HookAction = HookParam.() -> Unit

const val DEFAULT_PRIORITY = 50

fun Member.hookBefore(priority: Int = DEFAULT_PRIORITY, action: HookAction): HookHandle =
    Hooks.hook(
        this,
        priority,
        object : Hooks.Callback {
            override fun before(param: HookParam) = param.action()

            override fun after(param: HookParam) = Unit
        },
    )

fun Member.hookAfter(priority: Int = DEFAULT_PRIORITY, action: HookAction): HookHandle =
    Hooks.hook(
        this,
        priority,
        object : Hooks.Callback {
            override fun before(param: HookParam) = Unit

            override fun after(param: HookParam) = param.action()
        },
    )
