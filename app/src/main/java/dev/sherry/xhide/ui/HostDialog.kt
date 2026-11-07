package dev.sherry.xhide.ui

import android.content.Context
import android.graphics.Color
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable

/**
 * Draws Compose content inside the process that owns the data. The dialog is a ComponentDialog so
 * the ComposeView gets lifecycle and saved-state owners without an Activity, and the window theme is
 * a framework one because a host activity's theme is not ours to depend on.
 */
fun showComposeDialog(
    context: Context,
    directlyDismissable: Boolean = true,
    dismissOnTouchOutside: Boolean = directlyDismissable,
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
                    XhideTheme {
                        Surface(
                            modifier = Modifier.wrapContentSize(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 3.dp,
                        ) { content() }
                    }
                }
            }
        )

        show()
    }
}
