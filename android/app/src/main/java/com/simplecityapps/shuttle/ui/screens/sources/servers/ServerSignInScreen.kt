package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplecityapps.mediaprovider.R as MediaProviderR
import com.simplecityapps.mediaprovider.server.DiscoveredServer
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.mediaprovider.server.TriedKind
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.component.LinkSetting
import com.simplecityapps.shuttle.designsystem.component.S2ActionChip
import com.simplecityapps.shuttle.designsystem.component.S2Button
import com.simplecityapps.shuttle.designsystem.component.S2ButtonStyle
import com.simplecityapps.shuttle.designsystem.component.S2DialogContent
import com.simplecityapps.shuttle.designsystem.component.S2IconButton
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.component.S2TextField
import com.simplecityapps.shuttle.designsystem.preview.S2Preview
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.model.MediaProviderType

/** What the sign-in form asks its host to do. */
class ServerSignInActions(
    val onAddressChange: (String) -> Unit,
    val onUsernameChange: (String) -> Unit,
    val onPasswordChange: (String) -> Unit,
    val onRememberPasswordChange: (Boolean) -> Unit,
    val onAuthenticate: () -> Unit,
    val onRetry: () -> Unit,
    val onDismiss: () -> Unit,
    val onUseQuickConnect: () -> Unit,
    val onCancelQuickConnect: () -> Unit,
    val onOpenUrl: (String) -> Unit,
    val onChooseServer: (String) -> Unit,
    val onCancelPin: () -> Unit,
    val onShowAdvancedChange: (Boolean) -> Unit,
    val onAddHeader: () -> Unit,
    val onHeaderChange: (index: Int, name: String, value: String) -> Unit,
    val onRemoveHeader: (Int) -> Unit,
    val onTrustCertificate: () -> Unit,
    val onContinueUnencrypted: () -> Unit,
    val onConnectToAddress: () -> Unit,
    val onRetryConnect: () -> Unit,
    val onBackToServers: () -> Unit,
    val onSwitchType: (MediaProviderType) -> Unit,
)

/** A Jellyfin, Emby, Plex or Subsonic server's sign-in dialog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSignInDialog(
    uiState: ServerSignInUiState,
    actions: ServerSignInActions,
) {
    BasicAlertDialog(
        onDismissRequest = actions.onDismiss,
        properties = DialogProperties(dismissOnClickOutside = uiState.step.dismissesOnOutsideTap),
    ) {
        ServerSignInForm(uiState, actions)
    }
}

/** False while a sign-in is under way, so a stray tap (back from the browser, say) can't cancel it. Back still does. */
internal val ServerSignInStep.dismissesOnOutsideTap: Boolean
    get() = this == ServerSignInStep.Form || this is ServerSignInStep.Failed || this == ServerSignInStep.Connected

/** Whether the step carries its own Cancel, which goes back to the form where the dialog's would close it. */
private val ServerSignInStep.hasOwnButtons: Boolean
    get() = when (this) {
        is ServerSignInStep.AwaitingCode, is ServerSignInStep.AwaitingPin, is ServerSignInStep.ChoosingServer,
        is ServerSignInStep.UntrustedCertificate, is ServerSignInStep.UnencryptedAddress,
        -> true

        else -> false
    }

/**
 * The [ServerSignInDialog]'s surface, without its window. Under Robolectric a text field in a dialog window never
 * lets Compose idle, so tests render this.
 */
@Composable
internal fun ServerSignInForm(
    uiState: ServerSignInUiState,
    actions: ServerSignInActions,
) {
    val unreachable = uiState.step as? ServerSignInStep.ServerUnreachable
    val failed = uiState.step is ServerSignInStep.Failed
    // The view model only signs in from the form, so acting on a failed one goes back to it first
    val fromForm = { action: () -> Unit ->
        {
            if (failed) actions.onRetry()
            action()
        }
    }
    S2DialogContent(
        title = if (unreachable != null) {
            stringResource(R.string.media_provider_plex_unreachable_title, unreachable.server.name)
        } else {
            stringResource(uiState.type.longTitleRes)
        },
        onDismiss = actions.onDismiss,
        confirmLabel = when {
            unreachable != null -> stringResource(R.string.media_provider_button_connect)
            uiState.step.hasOwnButtons -> null
            !uiState.signsInWithPin -> stringResource(R.string.media_provider_button_authenticate)
            failed -> stringResource(R.string.dialog_button_retry)
            else -> stringResource(R.string.media_provider_button_sign_in_with_plex)
        },
        onConfirm = when {
            unreachable != null -> actions.onConnectToAddress
            failed && uiState.signsInWithPin -> actions.onRetry
            else -> fromForm(actions.onAuthenticate)
        },
        dismissLabel = if (uiState.step.hasOwnButtons) null else stringResource(R.string.dialog_button_cancel),
        confirmEnabled = uiState.step == ServerSignInStep.Form || failed || (unreachable != null && !unreachable.checking),
        // The wrong-type question sits with its button instead, above
        error = (uiState.step as? ServerSignInStep.Failed)?.error?.takeUnless { it is SignInError.OtherServerType }?.message(),
    ) {
        when (val step = uiState.step) {
            // One branch, so what's typed and focused survives the failure
            ServerSignInStep.Form, is ServerSignInStep.Failed ->
                if (uiState.signsInWithPin) {
                    PinSignInIntro(uiState)
                } else {
                    Column {
                        SignInFields(uiState, actions, fromForm(actions.onUseQuickConnect), Modifier.weight(1f, fill = false))
                        val otherType = (step as? ServerSignInStep.Failed)?.error as? SignInError.OtherServerType
                        if (otherType != null) SwitchTypeOffer(otherType, actions.onSwitchType)
                    }
                }

            ServerSignInStep.Authenticating -> Progress(
                stringResource(
                    R.string.media_provider_plex_connecting_to,
                    uiState.connectingTo ?: uiState.form.address.substringAfter("://").trimEnd('/'),
                ),
                showSpinner = true,
            )

            is ServerSignInStep.AwaitingCode -> QuickConnectCode(step.code, actions.onCancelQuickConnect)

            is ServerSignInStep.AwaitingPin -> SignInPinCode(step, onOpenBrowser = { actions.onOpenUrl(step.authUrl) }, onCancel = actions.onCancelPin)

            is ServerSignInStep.ChoosingServer -> ServerChoices(step.servers, actions.onChooseServer, actions.onCancelPin)

            is ServerSignInStep.ServerUnreachable -> ServerUnreachable(step, uiState.form.address, actions)

            ServerSignInStep.Connected -> Progress(stringResource(R.string.media_provider_authentication_success), showSpinner = false)

            is ServerSignInStep.UntrustedCertificate -> UntrustedCertificate(step, actions.onTrustCertificate, actions.onRetry)

            is ServerSignInStep.UnencryptedAddress -> UnencryptedAddress(step, actions.onContinueUnencrypted, actions.onRetry)
        }
    }
}

@Composable
private fun SignInFields(
    uiState: ServerSignInUiState,
    actions: ServerSignInActions,
    onUseQuickConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val form = uiState.form
    val required = stringResource(R.string.validation_field_required)
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(S2Spacing.small),
    ) {
        if (uiState.showProDisclosure) {
            S2Text(stringResource(R.string.paywall_server_disclosure))
        }
        val addressMissing = ServerSignInField.Address in form.missing
        var addressBlurred by rememberSaveable { mutableStateOf(false) }
        var addressFocused by remember { mutableStateOf(false) }
        val addressInvalid = addressBlurred && !addressMissing && form.address.isNotBlank() && !isValidServerAddress(form.address)
        OutlinedTextField(
            value = form.address,
            onValueChange = actions.onAddressChange,
            label = { S2Text(stringResource(R.string.media_provider_config_hint_address)) },
            supportingText = {
                S2Text(
                    when {
                        addressMissing -> required
                        addressInvalid -> stringResource(R.string.media_provider_address_invalid)
                        else -> stringResource(uiState.type.addressHelperRes)
                    },
                )
            },
            isError = addressMissing || addressInvalid,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged {
                    if (addressFocused && !it.isFocused) addressBlurred = true
                    addressFocused = it.isFocused
                },
        )
        if (uiState.addressSuggestions.isNotEmpty()) {
            AddressSuggestions(uiState.addressSuggestions, actions.onAddressChange)
        }
        // Quick Connect needs no password, so it comes first once the server reports it enabled
        when (uiState.quickConnect) {
            QuickConnectAvailability.Available -> S2Button(
                text = stringResource(R.string.media_provider_button_use_quick_connect),
                onClick = onUseQuickConnect,
                style = S2ButtonStyle.Filled,
                modifier = Modifier.fillMaxWidth(),
            )

            QuickConnectAvailability.TurnedOff -> S2Text(stringResource(R.string.media_provider_quick_connect_turned_off), style = MaterialTheme.typography.bodySmall)

            QuickConnectAvailability.NoAnswer -> S2Text(stringResource(R.string.media_provider_quick_connect_no_answer), style = MaterialTheme.typography.bodySmall)

            null -> Unit
        }
        val usernameMissing = ServerSignInField.Username in form.missing
        OutlinedTextField(
            value = form.username,
            onValueChange = actions.onUsernameChange,
            label = { S2Text(stringResource(R.string.media_provider_config_hint_username)) },
            supportingText = when {
                usernameMissing -> required
                uiState.acceptsApiKey -> stringResource(R.string.media_provider_config_helper_username_api_key)
                else -> null
            }?.let { helper -> { S2Text(helper) } },
            isError = usernameMissing,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        PasswordField(
            password = form.password,
            revealable = form.passwordRevealable,
            missing = ServerSignInField.Password in form.missing,
            onPasswordChange = actions.onPasswordChange,
        )
        SwitchRow(stringResource(R.string.media_provider_config_switch_remember_password), form.rememberPassword, actions.onRememberPasswordChange)
        AdvancedSection(form, actions)
    }
}

/** Pinned under the fields, so it shows however far they're scrolled. */
@Composable
private fun SwitchTypeOffer(
    error: SignInError.OtherServerType,
    onSwitchType: (MediaProviderType) -> Unit,
) {
    Column(
        modifier = Modifier.padding(top = S2Spacing.medium),
        verticalArrangement = Arrangement.spacedBy(S2Spacing.small),
    ) {
        S2Text(error.message())
        S2Button(
            text = stringResource(R.string.media_provider_button_add_as, stringResource(error.serverType.nameRes)),
            onClick = { onSwitchType(error.serverType) },
            style = S2ButtonStyle.Filled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A label at the start and its switch at the end; the whole row toggles. */
@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = S2Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        S2Text(label, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(S2Spacing.medium))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Custom headers for a reverse proxy in front of the server, behind a More options button as most servers need none. */
@Composable
private fun AdvancedSection(
    form: ServerSignInForm,
    actions: ServerSignInActions,
) {
    S2Button(
        text = stringResource(if (form.showAdvanced) R.string.media_provider_fewer_options else R.string.media_provider_more_options),
        onClick = { actions.onShowAdvancedChange(!form.showAdvanced) },
        style = S2ButtonStyle.Text,
    )
    if (!form.showAdvanced) return
    S2Text(stringResource(R.string.media_provider_custom_headers), style = MaterialTheme.typography.titleSmall)
    S2Text(stringResource(R.string.media_provider_custom_headers_helper), style = MaterialTheme.typography.bodySmall)
    form.headers.forEachIndexed { index, header ->
        Row(
            horizontalArrangement = Arrangement.spacedBy(S2Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = header.name,
                onValueChange = { actions.onHeaderChange(index, it, header.value) },
                label = { S2Text(stringResource(R.string.media_provider_header_name)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = header.value,
                onValueChange = { actions.onHeaderChange(index, header.name, it) },
                label = { S2Text(stringResource(R.string.media_provider_header_value)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            S2IconButton(
                icon = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.media_provider_remove_header),
                onClick = { actions.onRemoveHeader(index) },
            )
        }
    }
    S2Button(
        text = stringResource(R.string.media_provider_add_header),
        onClick = actions.onAddHeader,
        style = S2ButtonStyle.Outlined,
    )
}

/** The server's certificate isn't trusted: its fingerprint, to trust it for this server alone, or go back. */
@Composable
private fun UntrustedCertificate(
    step: ServerSignInStep.UntrustedCertificate,
    onTrust: () -> Unit,
    onBack: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
        S2Text(stringResource(R.string.media_provider_untrusted_certificate_title), style = MaterialTheme.typography.titleSmall)
        S2Text(stringResource(R.string.media_provider_untrusted_certificate_message, step.host))
        S2Text(step.displayedFingerprint, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(S2Spacing.small, Alignment.End),
        ) {
            S2Button(text = stringResource(R.string.dialog_button_cancel), onClick = onBack, style = S2ButtonStyle.Outlined)
            S2Button(text = stringResource(R.string.media_provider_trust_certificate), onClick = onTrust, style = S2ButtonStyle.Filled)
        }
    }
}

/** The address is plain http on the internet: say what travels unencrypted, to go on anyway or go back. */
@Composable
private fun UnencryptedAddress(
    step: ServerSignInStep.UnencryptedAddress,
    onContinue: () -> Unit,
    onBack: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
        S2Text(stringResource(R.string.media_provider_unencrypted_title), style = MaterialTheme.typography.titleSmall)
        S2Text(stringResource(R.string.media_provider_unencrypted_message, step.host))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(S2Spacing.small, Alignment.End),
        ) {
            S2Button(text = stringResource(R.string.dialog_button_cancel), onClick = onBack, style = S2ButtonStyle.Outlined)
            S2Button(text = stringResource(R.string.media_provider_continue_anyway), onClick = onContinue, style = S2ButtonStyle.Filled)
        }
    }
}

/** Servers that answered on the local network; tapping one fills in its address. */
@Composable
private fun AddressSuggestions(
    servers: List<DiscoveredServer>,
    onChoose: (String) -> Unit,
) {
    Column {
        S2Text(stringResource(R.string.media_provider_discovered_servers), style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(S2Spacing.small),
        ) {
            servers.forEach { server ->
                S2ActionChip(label = server.name, onClick = { onChoose(server.address) })
            }
        }
    }
}

/** Plex's form: what signing in with plex.tv does, before the confirm button opens the browser. */
@Composable
private fun PinSignInIntro(uiState: ServerSignInUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
        if (uiState.showProDisclosure) {
            S2Text(stringResource(R.string.paywall_server_disclosure))
        }
        S2Text(stringResource(R.string.media_provider_plex_sign_in_intro))
    }
}

/** The sign-in PIN, up until the user approves it in the browser (here, or on another device) or cancels. */
@Composable
private fun SignInPinCode(
    step: ServerSignInStep.AwaitingPin,
    onOpenBrowser: () -> Unit,
    onCancel: () -> Unit,
) {
    val minutes = step.expiresInSeconds / 60
    SignInCodeWait(
        instructions = stringResource(R.string.media_provider_plex_pin_instructions, step.linkUrl.removePrefix("https://")),
        code = step.code,
        waiting = stringResource(R.string.media_provider_plex_waiting_for_approval),
        expiry = if (minutes > 0) pluralStringResource(R.plurals.media_provider_code_expires, minutes, minutes) else null,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
            S2Button(
                text = stringResource(R.string.dialog_button_cancel),
                onClick = onCancel,
                style = S2ButtonStyle.Outlined,
            )
            S2Button(
                text = stringResource(R.string.media_provider_button_open_browser),
                onClick = onOpenBrowser,
                style = S2ButtonStyle.Tonal,
            )
        }
    }
}

/** The account's servers, the user's own first; tapping one signs in to it. */
@Composable
private fun ServerChoices(
    servers: List<ServerChoice>,
    onChoose: (String) -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(S2Spacing.small),
    ) {
        S2Text(stringResource(R.string.media_provider_plex_choose_server), style = MaterialTheme.typography.titleSmall)
        servers.forEach { server ->
            LinkSetting(
                title = server.name,
                summary = if (server.owned) null else stringResource(R.string.media_provider_plex_server_shared),
                onClick = { onChoose(server.id) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            S2Button(
                text = stringResource(R.string.dialog_button_cancel),
                onClick = onCancel,
                style = S2ButtonStyle.Outlined,
            )
        }
    }
}

/** No connection to the chosen server answered: what was tried, retry, or a typed address checked against the held token. */
@Composable
private fun ServerUnreachable(
    step: ServerSignInStep.ServerUnreachable,
    address: String,
    actions: ServerSignInActions,
) {
    val name = step.server.name
    val tried = step.tried.map { connection ->
        when (connection.kind) {
            TriedKind.Local -> stringResource(R.string.media_provider_plex_tried_local, connection.host.orEmpty())
            TriedKind.Remote -> stringResource(R.string.media_provider_plex_tried_remote, connection.host.orEmpty())
            TriedKind.Relay -> stringResource(R.string.media_provider_plex_tried_relay)
        }
    }.joinToString(", ")
    val error = when (step.addressError) {
        null -> null
        PlexAddressError.Invalid -> stringResource(R.string.media_provider_plex_address_invalid)
        PlexAddressError.Unencrypted -> stringResource(R.string.media_provider_plex_address_unencrypted)
        PlexAddressError.NoAnswer -> stringResource(R.string.media_provider_plex_address_no_answer, address)
        PlexAddressError.NotOnAccount -> stringResource(R.string.media_provider_plex_address_not_on_account)
        PlexAddressError.NotAccepted -> stringResource(R.string.media_provider_plex_address_not_accepted, name)
    }
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(S2Spacing.small),
    ) {
        S2Text(stringResource(R.string.media_provider_plex_unreachable_body, name))
        if (tried.isNotEmpty()) {
            S2Text(stringResource(R.string.media_provider_plex_unreachable_tried, tried), style = MaterialTheme.typography.bodySmall)
        }
        S2Text(stringResource(R.string.media_provider_plex_unreachable_hint, name), style = MaterialTheme.typography.bodySmall)
        S2TextField(
            value = address,
            onValueChange = actions.onAddressChange,
            label = stringResource(R.string.media_provider_plex_address_label),
            placeholder = stringResource(R.string.media_provider_plex_address_placeholder),
            supportingText = error ?: stringResource(R.string.media_provider_plex_address_helper),
            isError = error != null,
            enabled = !step.checking,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        if (step.checking) {
            Progress(stringResource(R.string.media_provider_plex_connecting_to, address), showSpinner = true)
        } else {
            S2Button(
                text = stringResource(R.string.media_provider_plex_try_again),
                onClick = actions.onRetryConnect,
                style = S2ButtonStyle.Text,
            )
            if (step.canChooseAnother) {
                S2Button(
                    text = stringResource(R.string.media_provider_plex_choose_another),
                    onClick = actions.onBackToServers,
                    style = S2ButtonStyle.Text,
                )
            }
        }
    }
}

/** Quick Connect's code, up until the user approves it in another Jellyfin client or cancels. */
@Composable
private fun QuickConnectCode(
    code: String,
    onCancel: () -> Unit,
) {
    SignInCodeWait(
        instructions = stringResource(R.string.media_provider_quick_connect_instructions),
        code = code,
        waiting = stringResource(R.string.media_provider_waiting_for_approval),
    ) {
        S2Button(
            text = stringResource(R.string.dialog_button_cancel),
            onClick = onCancel,
            style = S2ButtonStyle.Outlined,
        )
    }
}

/** A saved password can't be revealed: the toggle only shows once the field has been cleared. */
@Composable
private fun PasswordField(
    password: String,
    revealable: Boolean,
    missing: Boolean,
    onPasswordChange: (String) -> Unit,
) {
    var revealed by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = password,
        onValueChange = onPasswordChange,
        label = { S2Text(stringResource(R.string.media_provider_config_hint_password)) },
        supportingText = if (missing) ({ S2Text(stringResource(R.string.validation_field_required)) }) else null,
        isError = missing,
        singleLine = true,
        visualTransformation = if (revealed && revealable) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = if (revealable) {
            {
                IconButton(onClick = { revealed = !revealed }) {
                    Icon(
                        if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = stringResource(if (revealed) R.string.media_provider_config_hide_password else R.string.media_provider_config_show_password),
                    )
                }
            }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Progress(
    message: String,
    showSpinner: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = S2Spacing.medium),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(S2Spacing.medium),
    ) {
        if (showSpinner) CircularProgressIndicator()
        S2Text(message, textAlign = TextAlign.Center)
    }
}

@get:StringRes
private val MediaProviderType.longTitleRes: Int
    get() = when (this) {
        MediaProviderType.Jellyfin -> MediaProviderR.string.media_provider_title_long_jellyfin
        MediaProviderType.Emby -> MediaProviderR.string.media_provider_title_long_emby
        MediaProviderType.Plex -> MediaProviderR.string.media_provider_title_long_plex
        MediaProviderType.Subsonic -> MediaProviderR.string.media_provider_title_long_subsonic
        MediaProviderType.Shuttle, MediaProviderType.MediaStore -> error("$this has no sign-in")
    }

@get:StringRes
private val MediaProviderType.addressHelperRes: Int
    get() = when (this) {
        MediaProviderType.Subsonic -> R.string.media_provider_config_helper_address_subsonic
        else -> R.string.media_provider_config_helper_address
    }

private val previewActions = ServerSignInActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _, _ -> }, {}, {}, {}, {}, {}, {}, {})

@Preview
@Composable
private fun PlexSignIn() {
    S2Preview(darkTheme = false) {
        ServerSignInForm(
            ServerSignInUiState(MediaProviderType.Plex),
            previewActions,
        )
    }
}

@Preview
@Composable
private fun PlexSignInAwaitingPin() {
    S2Preview(darkTheme = false) {
        ServerSignInForm(
            ServerSignInUiState(MediaProviderType.Plex, step = ServerSignInStep.AwaitingPin("H7KQ", "https://app.plex.tv/auth", "https://plex.tv/link", 1800)),
            previewActions,
        )
    }
}

@Preview
@Composable
private fun PlexSignInChoosingServer() {
    S2Preview(darkTheme = false) {
        ServerSignInForm(
            ServerSignInUiState(
                MediaProviderType.Plex,
                step = ServerSignInStep.ChoosingServer(listOf(ServerChoice("home", "Home", owned = true), ServerChoice("friend", "Sam's Server", owned = false))),
            ),
            previewActions,
        )
    }
}

@Preview
@Composable
private fun JellyfinSignInMissingFields() {
    S2Preview(darkTheme = false) {
        ServerSignInForm(
            ServerSignInUiState(
                MediaProviderType.Jellyfin,
                ServerSignInForm(address = "", missing = setOf(ServerSignInField.Address, ServerSignInField.Username)),
            ),
            previewActions,
        )
    }
}

@Preview
@Composable
private fun JellyfinSignInAwaitingCode() {
    S2Preview(darkTheme = false) {
        ServerSignInForm(
            ServerSignInUiState(MediaProviderType.Jellyfin, step = ServerSignInStep.AwaitingCode("123456")),
            previewActions,
        )
    }
}

@Preview
@Composable
private fun EmbySignInConnected() {
    S2Preview(darkTheme = true) {
        ServerSignInForm(ServerSignInUiState(MediaProviderType.Emby, step = ServerSignInStep.Connected), previewActions)
    }
}

@Preview
@Composable
private fun JellyfinSignInFailed() {
    S2Preview(darkTheme = false) {
        ServerSignInForm(
            ServerSignInUiState(MediaProviderType.Jellyfin, step = ServerSignInStep.Failed(SignInError.Other("An error occurred. (401)"))),
            previewActions,
        )
    }
}
