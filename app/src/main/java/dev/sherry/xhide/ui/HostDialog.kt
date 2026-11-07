package dev.sherry.xhide.ui

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable

/**
 * Draws Compose content inside the process that owns the data. The dialog is a ComponentDialog so
 * the ComposeView gets lifecycle and saved-state owners without an Activity, and the window theme is
 * a framework one because a host activity's theme is not ours to depend on.
 *
 * [bottomSheet] pins the window to the bottom of the screen at 62% height (the V7 drawer). Window
 * dimensions are applied after show(), because a floating dialog window resets its layout params
 * when it is attached.
 */
fun showComposeDialog(
    context: Context,
    directlyDismissable: Boolean = true,
    dismissOnTouchOutside: Boolean = directlyDismissable,
    bottomSheet: Boolean = false,
    content: @Composable () -> Unit,
): ComponentDialog {
    val dialog = ComponentDialog(
        context,
        android.R.style.Theme_DeviceDefault_Light_Dialog_NoActionBar_MinWidth,
    )

    return dialog.apply {
        window?.apply {
            requestFeature(Window.FEATURE_NO_TITLE)
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        }

        setCancelable(directlyDismissable)
        // setCancelable governs the back key; this one governs taps outside the window.
        setCanceledOnTouchOutside(dismissOnTouchOutside)

        setContentView(
            ComposeView(context).apply {
                setContent {
                    XhideTheme(hostAppearance = true) {
                        val glass = Appearance.liquidGlass
                        // Window.setBackgroundBlurRadius is not part of the public SDK on every
                        // build. Reflection keeps this compilable; when it fails, the translucent
                        // surface and highlight border below still carry the glass look.
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            LaunchedEffect(glass) {
                                dialog.window?.let { w ->
                                    runCatching {
                                        w.javaClass
                                            .getMethod("setBackgroundBlurRadius", Int::class.javaPrimitiveType)
                                            .invoke(w, if (glass) 24 else 0)
                                    }
                                }
                            }
                        }
                        val shape = if (bottomSheet) {
                            RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
                        } else {
                            RoundedCornerShape(16.dp)
                        }
                        Surface(
                            modifier = (if (bottomSheet) Modifier.fillMaxSize() else Modifier.wrapContentSize())
                                .then(
                                    if (glass) {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
                                            shape = shape,
                                        )
                                    } else {
                                        Modifier
                                    }
                                ),
                            shape = shape,
                            color = if (glass) {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.86f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            tonalElevation = if (glass) 0.dp else 3.dp,
                        ) { content() }
                    }
                }
            }
        )

        show()

        if (bottomSheet) {
            window?.apply {
                setGravity(Gravity.BOTTOM)
                setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    (context.resources.displayMetrics.heightPixels * 0.62f).toInt(),
                )
                setDimAmount(0.5f)
                // The stock dialog animation scales from the centre; a bottom sheet should not.
                setWindowAnimations(0)
            }
        }
    }
}

/**
 * V7 settings drawer. The content lambda receives a dismiss callback so the sheet's close button
 * can tear down the very dialog that hosts it.
 */
fun showComposeSheet(
    context: Context,
    content: @Composable (dismiss: () -> Unit) -> Unit,
): ComponentDialog {
    var dialog: ComponentDialog? = null
    dialog = showComposeDialog(context, bottomSheet = true) {
        content { dialog?.dismiss() }
    }
    return dialog
}
