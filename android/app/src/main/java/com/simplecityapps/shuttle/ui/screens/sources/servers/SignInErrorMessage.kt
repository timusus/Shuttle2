package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.simplecityapps.shuttle.R

@Composable
internal fun SignInError.message(): String = when (this) {
    SignInError.WrongCredentials -> stringResource(R.string.media_provider_error_wrong_credentials)
    SignInError.QuickConnectExpired -> stringResource(R.string.media_provider_error_quick_connect_expired)
    SignInError.QuickConnectDenied -> stringResource(R.string.media_provider_error_quick_connect_denied)
    SignInError.LocalNetworkDenied -> stringResource(R.string.media_provider_error_local_network_denied)
    SignInError.PlexTvUnreachable -> stringResource(R.string.media_provider_error_plex_tv_unreachable)
    SignInError.PinExpired -> stringResource(R.string.media_provider_error_pin_expired)
    SignInError.NoServers -> stringResource(R.string.media_provider_error_plex_no_servers)
    SignInError.NotShared -> stringResource(R.string.media_provider_error_plex_not_shared)
    is SignInError.TokenRejected -> stringResource(R.string.media_provider_error_plex_token_rejected, serverName)
    SignInError.Unknown -> stringResource(R.string.media_provider_error_unknown)
    is SignInError.Other -> detail
}
