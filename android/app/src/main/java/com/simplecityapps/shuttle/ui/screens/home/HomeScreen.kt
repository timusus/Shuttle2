package com.simplecityapps.shuttle.ui.screens.home

import androidx.activity.compose.ReportDrawnWhen
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.BuildConfig
import com.simplecityapps.shuttle.R
import com.simplecityapps.shuttle.designsystem.component.EmptyState
import com.simplecityapps.shuttle.designsystem.component.LoadingState
import com.simplecityapps.shuttle.designsystem.component.S2Action
import com.simplecityapps.shuttle.designsystem.component.S2Button
import com.simplecityapps.shuttle.designsystem.component.S2ButtonSize
import com.simplecityapps.shuttle.designsystem.component.S2ButtonStyle
import com.simplecityapps.shuttle.designsystem.component.S2Card
import com.simplecityapps.shuttle.designsystem.component.S2Icon
import com.simplecityapps.shuttle.designsystem.component.S2IconButton
import com.simplecityapps.shuttle.designsystem.component.S2Menu
import com.simplecityapps.shuttle.designsystem.component.S2PullToRefreshBox
import com.simplecityapps.shuttle.designsystem.component.S2Scaffold
import com.simplecityapps.shuttle.designsystem.component.S2Text
import com.simplecityapps.shuttle.designsystem.component.S2TopBar
import com.simplecityapps.shuttle.designsystem.component.SectionHeader
import com.simplecityapps.shuttle.designsystem.component.SectionHeaderStyle
import com.simplecityapps.shuttle.designsystem.component.StateAction
import com.simplecityapps.shuttle.designsystem.component.TonalContainer
import com.simplecityapps.shuttle.designsystem.theme.S2IconSize
import com.simplecityapps.shuttle.designsystem.theme.S2ShelfTileWidth
import com.simplecityapps.shuttle.designsystem.theme.S2Spacing
import com.simplecityapps.shuttle.designsystem.theme.isLargeText
import com.simplecityapps.shuttle.model.SmartPlaylistId
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.ui.actions.MediaAction
import com.simplecityapps.shuttle.ui.common.mediaactions.MediaActionsTarget
import com.simplecityapps.shuttle.ui.shell.ScrollToTopOnReselect
import com.simplecityapps.shuttle.ui.shell.ShellTab
import com.simplecityapps.shuttle.ui.shell.adaptive.LocalShellLayout
import com.simplecityapps.shuttle.ui.shell.adaptive.ShellWidth
import com.simplecityapps.shuttle.ui.text.resId

data class HomeCallbacks(
    val onOpenSettings: () -> Unit = {},
    /** The empty state's "Add music": Sources, or the permission prompt while access isn't granted. */
    val onAddMusic: () -> Unit = {},
    val onConnectServer: () -> Unit = {},
    val onShuffleAll: () -> Unit = {},
    val onShuffleRandom: (ShuffleBy) -> Unit = {},
    val onOpenWhatsNew: () -> Unit = {},
    val onDismissWhatsNew: () -> Unit = {},
    /** The new design card's buttons and close icon; each one ends the card. */
    val onRedesignFeedback: () -> Unit = {},
    val onRedesignWhatsNew: () -> Unit = {},
    val onDismissRedesign: () -> Unit = {},
    /** The one-time Shuttle Podcasts card; shown after What's new. */
    val showPodcastsPromo: Boolean = false,
    val onGetPodcasts: () -> Unit = {},
    val onDismissPodcasts: () -> Unit = {},
    /** Pull to refresh: reloads the sections. */
    val onRefresh: () -> Unit = {},
    /** Opens an item's detail: an album, artist, playlist or genre. */
    val onOpenItem: (HomeItem) -> Unit = {},
    /** Plays, shuffles or queues an item: a play button, a genre tile's shuffle button, or a TalkBack action. */
    val onAction: (MediaAction) -> Unit = {},
    val onShowActions: (MediaActionsTarget) -> Unit = {},
    /** A section's "See all", shown only for a section with somewhere to go ([HomeSectionId.hasSeeAll]). */
    val onSeeAll: (HomeSectionId) -> Unit = {},
)

/** Home: Jump back in, then library shelves; the mini player stands in for a resume hero. */
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    callbacks: HomeCallbacks,
    modifier: Modifier = Modifier,
    /** Replaces the generic empty state while the library has no songs, so it can offer access. */
    emptyContent: (@Composable (Modifier) -> Unit)? = null,
) {
    // Fully drawn, for the startup metrics and the Baseline Profile (docs/performance/android-startup.md), once the
    // library has loaded: the sections, or the empty state.
    ReportDrawnWhen { uiState !is HomeUiState.Loading }
    S2Scaffold(
        modifier = modifier,
        // The shell pads destinations clear of the nav bar and player; the bar takes the status bar.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            S2TopBar(
                title = stringResource(R.string.shell_tab_home),
                actions = {
                    // Cold start has its own, larger Shuffle all.
                    if (uiState is HomeUiState.Content && !uiState.coldStart) {
                        var menuOpen by remember { mutableStateOf(false) }
                        S2IconButton(
                            icon = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.home_more),
                            onClick = { menuOpen = true },
                            modifier = Modifier.testTag(HOME_MORE_TAG),
                        )
                        S2Menu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            groups = listOf(
                                listOf(S2Action(stringResource(R.string.home_shuffle_all), callbacks.onShuffleAll, icon = Icons.Rounded.Shuffle)),
                                listOf(
                                    S2Action(stringResource(R.string.home_shuffle_random_artist), { callbacks.onShuffleRandom(ShuffleBy.Artist) }, icon = Icons.Rounded.Casino),
                                    S2Action(stringResource(R.string.home_shuffle_random_genre), { callbacks.onShuffleRandom(ShuffleBy.Genre) }),
                                    S2Action(stringResource(R.string.home_shuffle_random_year), { callbacks.onShuffleRandom(ShuffleBy.Year) }),
                                ),
                            ),
                        )
                    }
                    S2IconButton(icon = Icons.Rounded.Settings, contentDescription = stringResource(R.string.settings_menu_settings), onClick = callbacks.onOpenSettings)
                },
            )
        },
    ) { padding ->
        val contentModifier = Modifier.fillMaxSize().padding(padding)
        when (uiState) {
            HomeUiState.Loading -> LoadingState(contentModifier)

            HomeUiState.Empty -> if (emptyContent != null) {
                emptyContent(contentModifier)
            } else {
                Box(contentModifier, contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = stringResource(R.string.home_empty_title),
                        message = stringResource(R.string.home_empty_message),
                        action = StateAction(stringResource(R.string.home_add_music), callbacks.onAddMusic),
                        secondaryAction = StateAction(stringResource(R.string.sources_connect_server), callbacks.onConnectServer),
                    )
                }
            }

            // The bar's scroll behaviour sits inside the pull, so pulling down expands the bar before it refreshes.
            is HomeUiState.Content -> S2PullToRefreshBox(
                isRefreshing = uiState.refreshing,
                onRefresh = callbacks.onRefresh,
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                HomeContent(uiState, callbacks, Modifier.fillMaxSize())
            }
        }
    }
}

/** Cold start: nothing played yet, so Home shows Recently added, Genre picks and a prominent Shuffle all. */
val HomeUiState.Content.coldStart: Boolean
    get() = sections.any { it.id == HomeSectionId.ShuffleAll }

/** Whether a section's header offers "See all": only where there's a page of the whole list to open. */
val HomeSectionId.hasSeeAll: Boolean
    get() = seeAllPlaylist != null

/** The built-in smart playlist a section's "See all" opens. */
val HomeSectionId.seeAllPlaylist: SmartPlaylistId?
    get() = when (this) {
        HomeSectionId.RecentlyAdded -> SmartPlaylistId.RecentlyAdded
        HomeSectionId.RecentReleases -> SmartPlaylistId.RecentReleases
        HomeSectionId.HeavyRotation -> SmartPlaylistId.HeavyRotation
        HomeSectionId.Rediscover -> SmartPlaylistId.Rediscover
        else -> null
    }

@Composable
private fun HomeContent(
    content: HomeUiState.Content,
    homeCallbacks: HomeCallbacks,
    modifier: Modifier,
) {
    // Saved, so the tile that shares its artwork on the way back is still known after a config change or process death.
    val opened = rememberSaveable { mutableStateOf<String?>(null) }
    CompositionLocalProvider(LocalOpenedHomeTile provides opened) {
        HomeShelves(content, homeCallbacks, modifier)
    }
}

/** Composes one section's tiles under [LocalHomeSection], with [callbacks] noting which of its tiles is opened. */
@Composable
private fun HomeSectionTiles(
    section: HomeSectionId,
    callbacks: HomeCallbacks,
    tiles: @Composable (HomeCallbacks) -> Unit,
) {
    val opened = LocalOpenedHomeTile.current
    val tracking = remember(callbacks, section, opened) {
        if (opened == null) {
            callbacks
        } else {
            callbacks.copy(onOpenItem = { item ->
                opened.value = homeTileId(section, item)
                callbacks.onOpenItem(item)
            })
        }
    }
    CompositionLocalProvider(LocalHomeSection provides section) { tiles(tracking) }
}

@Composable
private fun HomeShelves(
    content: HomeUiState.Content,
    callbacks: HomeCallbacks,
    modifier: Modifier,
) {
    val wide = LocalShellLayout.current.width >= ShellWidth.Medium
    val largeText = isLargeText()
    val columns = jumpBackInColumns(widthAtLeastMedium = wide, largeText = largeText)
    val shelfTileWidth = if (wide) S2ShelfTileWidth.wide else S2ShelfTileWidth.compact
    // The lead section's header is a headline; the rest are shelf titles, set apart by a wider gap.
    val leadSection = content.sections.firstOrNull { it.id != HomeSectionId.ShuffleAll && it.items.isNotEmpty() }?.id
    val listState = rememberLazyListState()
    ScrollToTopOnReselect(ShellTab.Home, listState)
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(bottom = S2Spacing.large)
    ) {
        if (content.showRedesign) {
            item(key = "redesign") { RedesignCard(callbacks, Modifier.animateItem()) }
        }
        if (content.showWhatsNew) {
            item(key = "whats-new") { WhatsNewCard(callbacks, Modifier.animateItem()) }
        }
        if (callbacks.showPodcastsPromo) {
            item(key = "podcasts-promo") { PodcastsPromoCard(callbacks, Modifier.animateItem()) }
        }
        // Cold start's Shuffle all leads, above the shelves: the one sure thing to do with a new library.
        if (content.coldStart) {
            item(key = HomeSectionId.ShuffleAll.name) { ColdStartCard(callbacks, Modifier.animateItem()) }
        }
        content.sections.forEach { section ->
            when {
                section.id == HomeSectionId.ShuffleAll || section.items.isEmpty() -> Unit

                section.id == HomeSectionId.JumpBackIn -> {
                    header(section, lead = section.id == leadSection, callbacks)
                    item(key = section.id.name) {
                        HomeSectionTiles(section.id, callbacks) { tracking ->
                            JumpBackInGrid(
                                items = section.items,
                                progress = section.progress,
                                covers = content.covers,
                                columns = columns,
                                callbacks = tracking,
                                modifier = Modifier.animateItem().padding(horizontal = S2Spacing.medium),
                            )
                        }
                    }
                }

                else -> shelf(section, lead = section.id == leadSection, content.covers, shelfTileWidth, largeText, callbacks)
            }
        }
    }
}

private fun LazyListScope.header(
    section: HomeSection,
    lead: Boolean,
    callbacks: HomeCallbacks,
) {
    item(key = "${section.id.name}:header") {
        SectionHeader(
            title = stringResource(section.title.stringRes),
            subtitle = section.subtitle?.let { stringResource(it.resId) },
            style = if (lead) SectionHeaderStyle.Headline else SectionHeaderStyle.Title,
            action = if (section.id.hasSeeAll) stringResource(R.string.home_see_all) else null,
            onAction = { callbacks.onSeeAll(section.id) },
            modifier = Modifier.animateItem().padding(top = if (lead) S2Spacing.xsmall else S2Spacing.medium),
        )
    }
}

/**
 * A horizontally scrolling row of [HomeShelfTile]s, each title and subtitle below its cover rather than over it, where
 * they'd clash with text printed on the art. A shelf of more than one kind of item says which each is.
 */
private fun LazyListScope.shelf(
    section: HomeSection,
    lead: Boolean,
    covers: Map<String, List<Song>>,
    tileWidth: Dp,
    largeText: Boolean,
    callbacks: HomeCallbacks,
) {
    header(section, lead, callbacks)
    val mixed = section.items.map { it.kind }.distinct().size > 1
    item(key = section.id.name) {
        HomeSectionTiles(section.id, callbacks) { tracking ->
            LazyRow(
                modifier = Modifier.animateItem(),
                contentPadding = PaddingValues(horizontal = S2Spacing.medium),
                horizontalArrangement = Arrangement.spacedBy(S2Spacing.smallMedium),
            ) {
                items(section.items, key = { it.key }) { item ->
                    HomeShelfTile(
                        item = item,
                        covers = covers[item.key].orEmpty(),
                        mixed = mixed,
                        width = tileWidth,
                        largeText = largeText,
                        callbacks = tracking,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

private val HomeSectionTitle.stringRes: Int
    @StringRes get() = when (this) {
        HomeSectionTitle.JumpBackIn -> R.string.home_jump_back_in
        HomeSectionTitle.ThisMorning -> R.string.home_this_morning
        HomeSectionTitle.ThisAfternoon -> R.string.home_this_afternoon
        HomeSectionTitle.Tonight -> R.string.home_tonight
        HomeSectionTitle.HeavyRotation -> R.string.home_heavy_rotation
        HomeSectionTitle.Rediscover -> R.string.home_rediscover
        HomeSectionTitle.RecentlyAdded -> R.string.home_recently_added
        HomeSectionTitle.RecentReleases -> R.string.home_recent_releases
        HomeSectionTitle.GenrePicks -> R.string.home_genre_picks
        HomeSectionTitle.ShuffleAll -> R.string.home_shuffle_all
    }

/** Cold start: nothing played yet, so nothing to suggest from. A full-width Shuffle all and a line on how Home fills in. */
@Composable
private fun ColdStartCard(
    callbacks: HomeCallbacks,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small),
        verticalArrangement = Arrangement.spacedBy(S2Spacing.smallMedium),
    ) {
        S2Button(
            text = stringResource(R.string.home_shuffle_all),
            onClick = callbacks.onShuffleAll,
            icon = Icons.Rounded.Shuffle,
            size = S2ButtonSize.Medium,
            modifier = Modifier.fillMaxWidth().testTag(HOME_SHUFFLE_ALL_TAG),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(S2Spacing.small)) {
            S2Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            S2Text(
                text = stringResource(R.string.home_cold_start_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(HOME_COLD_START_HINT_TAG),
            )
        }
    }
}

const val HOME_SHUFFLE_ALL_TAG = "home.shuffleAll"
const val HOME_MORE_TAG = "home.more"
const val HOME_COLD_START_HINT_TAG = "home.coldStartHint"

@Composable
private fun WhatsNewCard(
    callbacks: HomeCallbacks,
    modifier: Modifier = Modifier,
) {
    S2Card(modifier = modifier.fillMaxWidth().padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small)) {
        Row(modifier = Modifier.padding(start = S2Spacing.medium, top = S2Spacing.smallMedium), verticalAlignment = Alignment.CenterVertically) {
            HomeCardIcon(Icons.Rounded.Info)
            S2Text(
                text = stringResource(R.string.home_whats_new_title, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(horizontal = S2Spacing.smallMedium),
            )
            S2IconButton(icon = Icons.Rounded.Close, contentDescription = stringResource(R.string.home_whats_new_dismiss), onClick = callbacks.onDismissWhatsNew)
        }
        S2Text(
            text = stringResource(R.string.home_whats_new_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = S2Spacing.medium),
        )
        S2Button(
            text = stringResource(R.string.home_whats_new_open),
            onClick = callbacks.onOpenWhatsNew,
            style = S2ButtonStyle.Text,
            modifier = Modifier.padding(S2Spacing.xsmall),
        )
    }
}

@Composable
private fun HomeCardIcon(icon: ImageVector) {
    TonalContainer(containerColor = MaterialTheme.colorScheme.primaryContainer, size = S2IconSize.container) {
        S2Icon(icon, contentDescription = null, modifier = Modifier.size(S2IconSize.medium), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
private fun RedesignCard(
    callbacks: HomeCallbacks,
    modifier: Modifier = Modifier,
) {
    S2Card(modifier = modifier.fillMaxWidth().padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small)) {
        Row(modifier = Modifier.padding(start = S2Spacing.medium, top = S2Spacing.smallMedium), verticalAlignment = Alignment.CenterVertically) {
            HomeCardIcon(Icons.Rounded.AutoAwesome)
            S2Text(
                text = stringResource(R.string.home_redesign_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(horizontal = S2Spacing.smallMedium),
            )
            S2IconButton(icon = Icons.Rounded.Close, contentDescription = stringResource(R.string.home_redesign_dismiss), onClick = callbacks.onDismissRedesign)
        }
        S2Text(
            text = stringResource(R.string.home_redesign_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small),
        )
        Row(modifier = Modifier.padding(S2Spacing.xsmall), horizontalArrangement = Arrangement.spacedBy(S2Spacing.xsmall)) {
            S2Button(text = stringResource(R.string.home_redesign_discord), onClick = callbacks.onRedesignFeedback, style = S2ButtonStyle.Text)
            S2Button(text = stringResource(R.string.home_whats_new_open), onClick = callbacks.onRedesignWhatsNew, style = S2ButtonStyle.Text)
        }
    }
}

@Composable
private fun PodcastsPromoCard(
    callbacks: HomeCallbacks,
    modifier: Modifier = Modifier,
) {
    S2Card(modifier = modifier.fillMaxWidth().padding(horizontal = S2Spacing.medium, vertical = S2Spacing.small)) {
        Row(modifier = Modifier.padding(start = S2Spacing.medium, top = S2Spacing.smallMedium), verticalAlignment = Alignment.CenterVertically) {
            S2Icon(Icons.Rounded.Podcasts, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            S2Text(
                text = stringResource(R.string.home_podcasts_promo_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(horizontal = S2Spacing.smallMedium),
            )
            S2IconButton(icon = Icons.Rounded.Close, contentDescription = stringResource(R.string.home_podcasts_promo_dismiss), onClick = callbacks.onDismissPodcasts)
        }
        S2Text(
            text = stringResource(R.string.home_podcasts_promo_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = S2Spacing.medium),
        )
        S2Button(
            text = stringResource(R.string.home_podcasts_promo_open),
            onClick = callbacks.onGetPodcasts,
            style = S2ButtonStyle.Text,
            modifier = Modifier.padding(S2Spacing.xsmall),
        )
    }
}
