package dev.sherry.xhide.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import dev.sherry.xhide.core.Prefs

/**
 * Appearance preferences live in WeChat's MMKV store, so this object must only be touched from the
 * injected (host) process. The module's own process cannot reach that store; XhideTheme is called
 * with hostAppearance = false there and never reads these values.
 *
 * Compose snapshot state is deliberate: XhideTheme reads the values during composition, so flipping
 * a switch inside the still-open settings dialog repaints the whole tree immediately instead of
 * waiting for the dialog to be reopened.
 */
object Appearance {
    const val KEY_LIQUID_GLASS = "ui_liquid_glass"
    const val KEY_MONET_COLOR = "ui_monet_color"

    // The module's own Activity also draws V7 cards, and MMKV is unreachable there. Falling back to
    // the defaults keeps the object safe to initialise in either process.
    var liquidGlass by mutableStateOf(
        runCatching { Prefs.getBool(KEY_LIQUID_GLASS, true) }.getOrDefault(true)
    )
    var monetColor by mutableStateOf(
        runCatching { Prefs.getBool(KEY_MONET_COLOR, true) }.getOrDefault(true)
    )

    fun setGlassEnabled(value: Boolean) {
        runCatching { Prefs.putBool(KEY_LIQUID_GLASS, value) }
        liquidGlass = value
    }

    fun setMonetEnabled(value: Boolean) {
        runCatching { Prefs.putBool(KEY_MONET_COLOR, value) }
        monetColor = value
    }
}

private val IndigoDark = Color(0xFF8B96F2)
private val IndigoLight = Color(0xFF4E5BCE)

@Composable
fun XhideTheme(
    hostAppearance: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    // Wallpaper-derived colours need API 31. Below that, and whenever 莫奈取色 is off, fall back to
    // the fixed V5 indigo so the two switches stay independent on every supported device.
    val dynamic = hostAppearance &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        Appearance.monetColor
    val context = LocalContext.current
    val colorScheme = when {
        dynamic && dark -> dynamicDarkColorScheme(context)
        dynamic && !dark -> dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = IndigoDark, secondary = IndigoDark, tertiary = IndigoDark)
        else -> lightColorScheme(primary = IndigoLight, secondary = IndigoLight, tertiary = IndigoLight)
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}
