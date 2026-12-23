package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.ui.common.ConsumeEvents
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel

/**
 * Shows a [type] server's sign-in dialog. Its ViewModel lives only as long as the dialog, so each opening starts
 * from the saved login. [onConnected] runs as soon as the server is signed in; the dialog closes shortly after,
 * through [onDismiss]. An address that turns out to be another type of server can switch the dialog to that type, so
 * [onConnected] reports the type signed in to.
 */
@Composable
fun ServerSignInRoute(
    type: MediaProviderType,
    onConnected: (MediaProviderType) -> Unit,
    onDismiss: () -> Unit,
) {
    var current by rememberSaveable(type) { mutableStateOf(type) }
    var carriedAddress by rememberSaveable(type) { mutableStateOf<String?>(null) }
    val viewModel = assistedMetroViewModel<ServerSignInViewModel, ServerSignInViewModel.Factory>(
        viewModelStoreOwner = rememberViewModelStoreOwner(),
        key = current.name,
    ) { create(current) }
    LaunchedEffect(viewModel) {
        val address = carriedAddress ?: return@LaunchedEffect
        // Clears a failure left from switching away
        viewModel.onRetry()
        viewModel.onAddressChange(address)
        carriedAddress = null
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnConnected by rememberUpdatedState(onConnected)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val uriHandler = LocalUriHandler.current
    // No browser to open leaves the PIN on screen, for plex.tv/link on another device
    val openUrl: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }

    ConsumeEvents(uiState.events, viewModel::onEventHandled) { event ->
        when (event) {
            ServerSignInEvent.Connected -> currentOnConnected(current)
            ServerSignInEvent.Finished -> currentOnDismiss()
            is ServerSignInEvent.OpenUrl -> openUrl(event.url)
        }
    }

    LocalNetworkPermissionPrompt(uiState.localNetworkRequested, viewModel::onLocalNetworkResult)

    val actions = remember(viewModel, uriHandler) {
        ServerSignInActions(
            onAddressChange = viewModel::onAddressChange,
            onUsernameChange = viewModel::onUsernameChange,
            onPasswordChange = viewModel::onPasswordChange,
            onRememberPasswordChange = viewModel::onRememberPasswordChange,
            onAuthenticate = viewModel::onAuthenticate,
            onRetry = viewModel::onRetry,
            onDismiss = { currentOnDismiss() },
            onUseQuickConnect = viewModel::onUseQuickConnect,
            onCancelQuickConnect = viewModel::onCancelQuickConnect,
            onOpenUrl = openUrl,
            onChooseServer = viewModel::onChooseServer,
            onCancelPin = viewModel::onCancelPin,
            onShowAdvancedChange = viewModel::onShowAdvancedChange,
            onAddHeader = viewModel::onAddHeader,
            onHeaderChange = viewModel::onHeaderChange,
            onRemoveHeader = viewModel::onRemoveHeader,
            onTrustCertificate = viewModel::onTrustCertificate,
            onConnectToAddress = viewModel::onConnectToAddress,
            onRetryConnect = viewModel::onRetryConnect,
            onBackToServers = viewModel::onBackToServers,
            onSwitchType = { other ->
                carriedAddress = viewModel.uiState.value.form.address
                viewModel.onLeave()
                current = other
            },
        )
    }
    ServerSignInDialog(uiState, actions)
}

/**
 * Asks for Android 17's local-network permission each time the sign-in holds LAN access for it ([requested] turns
 * true; enforced from targetSdk 37), and reports the answer through [onResult].
 */
@Composable
internal fun LocalNetworkPermissionPrompt(
    requested: Boolean,
    onResult: (Boolean) -> Unit,
) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onResult)
    LaunchedEffect(requested) {
        if (requested) launcher.launch(LocalNetworkPermission.NAME)
    }
}
