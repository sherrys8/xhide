package dev.sherry.xhide.boot

import android.app.Activity

object Loaders {

    val BOOT: ClassLoader = Activity::class.java.classLoader!!

    val MODULE: ClassLoader = Loaders::class.java.classLoader!!
}
