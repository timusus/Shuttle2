package com.simplecityapps.shuttle.ui.screens.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.ui.actions.NavigationTarget
import com.simplecityapps.shuttle.ui.common.ConsumeEvents
import com.simplecityapps.shuttle.ui.common.mediaactions.MediaActionsHost
import com.simplecityapps.shuttle.ui.screens.library.GenreRoute
import com.simplecityapps.shuttle.ui.screens.library.LibraryAvailability
import com.simplecityapps.shuttle.ui.screens.library.LibraryEmptyScreen
import com.simplecityapps.shuttle.ui.screens.library.LibraryEmptyViewModel
import com.simplecityapps.shuttle.ui.screens.library.PlaylistRoute
import com.simplecityapps.shuttle.ui.screens.library.SmartPlaylistRoute
import com.simplecityapps.shuttle.ui.screens.library.openTarget
import com.simplecityapps.shuttle.ui.screens.library.rememberMusicAccessRequests
import com.simplecityapps.shuttle.ui.screens.library.rememberTrialOffer
import com.simplecityapps.shuttle.ui.screens.library.route
import com.simplecityapps.shuttle.ui.screens.settings.SettingsDestinationRoute
import com.simplecityapps.shuttle.ui.screens.settings.WhatsNewRoute
import com.simplecityapps.shuttle.ui.screens.settings.model.SettingsDestination
import com.simplecityapps.shuttle.ui.screens.sources.MusicAccess
import com.simplecityapps.shuttle.ui.screens.sources.ServerTypePickerRoute
import com.simplecityapps.shuttle.ui.shell.AppNavigator
import com.simplecityapps.shuttle.ui.shell.HomeRoute
import com.simplecityapps.shuttle.ui.shell.LocalShellSnackbarHostState
import com.simplecityapps.shuttle.ui.shell.SettingsRoute
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.launch

private const val DISCORD_INVITE = "https://discord.gg/YkhSuHJ"

internal fun openDiscord(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, DISCORD_INVITE.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // codehealth-ignore empty-catch: no browser (some TVs, stripped ROMs); there is nowhere to send the user
    }
}

fun EntryProviderScope<NavKey>.homeEntries(navigator: AppNavigator) {
    entry<HomeRoute> {
        HomeDestination(onOpen = navigator::open, onNavigate = navigator::openTarget)
    }
}

@Composable
private fun HomeDestination(
    onOpen: (NavKey) -> Unit,
    onNavigate: (NavigationTarget) -> Unit,
    viewModel: HomeViewModel = metroViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // Home reloads as it comes on screen, and while it's off screen only as the hour turns
    HomeVisibilityEffect(viewModel::onVisibilityChanged)
    val context = LocalContext.current
    val promoViewModel: PodcastsPromoViewModel = metroViewModel()
    val showPodcastsPromo by promoViewModel.uiState.collectAsStateWithLifecycle()
    val emptyViewModel: LibraryEmptyViewModel = metroViewModel()
    val emptyState by emptyViewModel.uiState.collectAsStateWithLifecycle()
    val accessRequests = rememberMusicAccessRequests(emptyViewModel)
    val trialOffer = rememberTrialOffer()
    val snackbarHostState = LocalShellSnackbarHostState.current
    val analyticsNoticeMessage = stringResource(R.string.home_analytics_notice_message)
    val analyticsNoticeAction = stringResource(R.string.home_analytics_notice_action)
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var connectingServer by rememberSaveable { mutableStateOf(false) }
    if (connectingServer) {
        ServerTypePickerRoute(onDismissRequest = { connectingServer = false })
    }
    MediaActionsHost(onNavigate = onNavigate) { actions ->
        (uiState as? HomeUiState.Content)?.let { content ->
            ConsumeEvents(content.events, onConsumed = viewModel::onEventHandled) { event ->
                when (event) {
                    is HomeEvent.PlayShelf -> actions.dispatch(event.action)

                    is HomeEvent.ShuffleRandom -> {
                        actions.dispatch(event.action)
                        scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.home_shuffle_random_picked, event.label)) }
                    }

                    HomeEvent.NothingToShuffle -> scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.home_shuffle_random_empty)) }

                    HomeEvent.AnalyticsNowOn -> {
                        val result = snackbarHostState.showSnackbar(analyticsNoticeMessage, actionLabel = analyticsNoticeAction, duration = SnackbarDuration.Long)
                        if (result == SnackbarResult.ActionPerformed) onOpen(SettingsDestinationRoute(SettingsDestination.Privacy))
                    }
                }
            }
        }
        HomeScreen(
            uiState = uiState,
            callbacks = HomeCallbacks(
                onOpenSettings = { onOpen(SettingsRoute) },
                onAddMusic = {
                    val needsAccess = (emptyState as? LibraryAvailability.Empty)?.access.let { it != null && it != MusicAccess.Granted }
                    if (needsAccess) accessRequests.request() else onOpen(SettingsDestinationRoute(SettingsDestination.Sources))
                },
                onConnectServer = { connectingServer = true },
                onShuffleAll = { viewModel.shuffleAll()?.let(actions::dispatch) },
                onShuffleRandom = viewModel::shuffleRandom,
                onOpenWhatsNew = {
                    viewModel.onWhatsNewHandled()
                    onOpen(WhatsNewRoute)
                },
                onDismissWhatsNew = viewModel::onWhatsNewHandled,
                onRedesignFeedback = {
                    viewModel.onRedesignHandled()
                    openDiscord(context)
                },
                onRedesignWhatsNew = {
                    viewModel.onRedesignHandled()
                    onOpen(WhatsNewRoute)
                },
                onDismissRedesign = viewModel::onRedesignHandled,
                showPodcastsPromo = showPodcastsPromo,
                onGetPodcasts = promoViewModel::onGetIt,
                onDismissPodcasts = promoViewModel::onDismiss,
                onOpenItem = { item -> onOpen(item.route) },
                onRefresh = viewModel::refresh,
                onAction = actions::dispatch,
                onShowActions = actions::showActions,
                onSeeAll = { section -> section.seeAllPlaylist?.let { onOpen(SmartPlaylistRoute(it.id)) } },
            ),
            emptyContent = (emptyState as? LibraryAvailability.Empty)?.let { empty ->
                @Composable { modifier: Modifier ->
                    LibraryEmptyScreen(
                        state = empty,
                        onAllowAccess = accessRequests.request,
                        onOpenAppSettings = accessRequests.openAppSettings,
                        onScan = emptyViewModel::onScan,
                        onConnectServer = { connectingServer = true },
                        modifier = modifier,
                        trialOffer = trialOffer,
                    )
                }
            },
        )
    }
}

/**
 * Tells [onVisibilityChanged] whether Home is on screen: shown while its entry is composed and the app is started. The
 * shell's NavDisplay composes only the scene on show, so another tab, or a screen pushed over Home, disposes the entry
 * and this reports it hidden; coming back composes it again (AppShellTest).
 */
@Composable
internal fun HomeVisibilityEffect(onVisibilityChanged: (Boolean) -> Unit) {
    val onChanged by rememberUpdatedState(onVisibilityChanged)
    LifecycleStartEffect(Unit) {
        onChanged(true)
        onStopOrDispose { onChanged(false) }
    }
}

/** The screen that opens [this]: its album, artist, playlist, smart playlist or genre. */
val HomeItem.route: NavKey
    get() = when (this) {
        is HomeItem.AlbumItem -> album.route
        is HomeItem.ArtistItem -> albumArtist.route
        is HomeItem.PlaylistItem -> PlaylistRoute(playlist.id)
        is HomeItem.SmartPlaylistItem -> SmartPlaylistRoute(smartPlaylistId.id)
        is HomeItem.GenreItem -> GenreRoute(genre.name)
    }
