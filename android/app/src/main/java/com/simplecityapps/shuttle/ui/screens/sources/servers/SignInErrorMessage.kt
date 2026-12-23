package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.model.MediaProviderType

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
    is SignInError.OtherServerType -> stringResource(R.string.media_provider_error_other_server_type, stringResource(serverType.nameRes))
    is SignInError.NotAMediaServer -> stringResource(R.string.media_provider_error_not_a_media_server, stringResource(expected.nameRes))
    SignInError.NoAnswer -> stringResource(R.string.media_provider_error_no_answer)
    SignInError.InsecureConnection -> stringResource(R.string.media_provider_error_insecure_connection)
    SignInError.Unknown -> stringResource(R.string.media_provider_error_unknown)
    is SignInError.Other -> detail
}

@get:StringRes
internal val MediaProviderType.nameRes: Int
    get() = when (this) {
        MediaProviderType.Jellyfin -> R.string.media_provider_title_jellyfin
        MediaProviderType.Emby -> R.string.media_provider_title_emby
        MediaProviderType.Plex -> R.string.media_provider_title_plex
        MediaProviderType.Subsonic -> R.string.media_provider_title_subsonic
        MediaProviderType.Shuttle, MediaProviderType.MediaStore -> error("$this has no sign-in")
    }
