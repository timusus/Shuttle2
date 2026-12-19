package com.simplecityapps.shuttle.ui.common.utils

import android.content.ClipData.newPlainText
import android.os.Build.VERSION.SDK_INT
import android.os.Build.VERSION_CODES.TIRAMISU
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.ui.shell.LocalShellSnackbarHostState
import kotlinx.coroutines.launch

/** Returns a function to copy a text to the clipboard. */
@Composable
fun rememberCopyToClipboard(): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = LocalShellSnackbarHostState.current
    val copiedMessage = stringResource(R.string.copied_to_clipboard)

    return remember(clipboard, scope, snackbarHostState, copiedMessage) {
        { text ->
            scope.launch {
                clipboard.setClipEntry(ClipEntry(newPlainText(text, text)))

                if (SDK_INT < TIRAMISU) {
                    snackbarHostState.showSnackbar(copiedMessage)
                }
            }
        }
    }
}
