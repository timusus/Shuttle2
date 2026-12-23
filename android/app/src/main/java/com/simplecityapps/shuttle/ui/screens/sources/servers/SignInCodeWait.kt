package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.component.InlineLoadingIndicator
import com.simplecityapps.shuttle.designsystem.component.S2Button
import com.simplecityapps.shuttle.designsystem.component.S2ButtonStyle
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.ui.common.utils.rememberCopyToClipboard

/**
 * A sign-in code waiting to be approved elsewhere: [instructions], the [code] with a Copy action, how long it lasts
 * ([expiry]), a spinner labelled [waiting], then the [actions]. Scrolls, so large text never clips the actions.
 */
@Composable
internal fun SignInCodeWait(
    instructions: String,
    code: String,
    waiting: String,
    expiry: String? = null,
    actions: @Composable () -> Unit,
) {
    val copy = rememberCopyToClipboard()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = S2Spacing.medium),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(S2Spacing.medium),
    ) {
        S2Text(instructions, textAlign = TextAlign.Center)
        S2Text(
            code,
            // Spaced out so TalkBack reads each character rather than a word
            modifier = Modifier.semantics { contentDescription = code.toList().joinToString(" ") },
            style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace),
            textAlign = TextAlign.Center,
        )
        S2Button(
            text = stringResource(R.string.media_provider_button_copy_code),
            onClick = { copy(code) },
            style = S2ButtonStyle.Text,
        )
        if (expiry != null) {
            S2Text(expiry, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
        // One node, so TalkBack reads the label once rather than the spinner's "Loading" too
        Column(
            modifier = Modifier.clearAndSetSemantics { contentDescription = waiting },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(S2Spacing.small),
        ) {
            InlineLoadingIndicator()
            S2Text(waiting, textAlign = TextAlign.Center)
        }
        actions()
    }
}
