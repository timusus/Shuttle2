import os
import Shared
import SwiftUI

/// Shows recent searches while empty, and results by section while typing; a tap keeps the query as a recent search.
struct SearchView: View {
    let navigator: Navigator

    @Environment(\.appServices) private var appServices
    @State private var query = ""
    @State private var isSearchPresented = false

    private var services: AppServices { appServices.required }

    var body: some View {
        let _ = StartupTrace.mark(.search, .body)
        let models = services.viewModels.viewModel(AppTab.search.cacheKey) {
            SearchModels(graph: services.graph)
        }
        LibraryNowPlayingReader { nowPlaying in
            Observing(models.search.uiState, models.actions.uiState) { state, actions in
                let _ = StartupTrace.content(.search, loaded: true)
                SearchContentView(
                    state: state,
                    nowPlaying: nowPlaying,
                    onSelectRecent: { query = $0 },
                    onRemoveRecent: { models.search.onRemoveRecentSearch(query: $0) },
                    onSelectAll: { models.search.onSelectAll() },
                    onToggleCategory: { models.search.onToggleCategory(category: $0) },
                    onOpen: { route in
                        models.search.onResultChosen()
                        navigator.open(route)
                    },
                    onPlaySong: { index in
                        if let action = models.search.playSong(index: Int32(index)) { models.actions.send(action, intent: services.playIntent) }
                    },
                    onPlay: { models.actions.send(models.search.play(selection: $0), intent: services.playIntent) },
                    onAction: { models.actions.send($0, intent: services.playIntent) }
                )
                .mediaActionResults(actions.events, handled: { models.actions.onEventHandled(id: $0) }, send: { models.actions.send($0, intent: services.playIntent) })
            }
        }
        .onAppear { StartupTrace.mark(.search, .appear) }
        // A search opened before the warm-up has run builds the index itself; this only starts it sooner
        .onAppear { services.searchWarmUp.start() }
        .navigationTitle(AppTab.search.title)
        .searchable(text: $query, isPresented: $isSearchPresented, placement: .navigationBarDrawer(displayMode: .always), prompt: "Artists, Albums, Songs")
        .onSubmit(of: .search) { models.search.onSearch() }
        .onChange(of: query) { _, new in models.search.onQueryChange(query: new) }
        .onAppear {
            // The field and the ViewModel agree on the query, whichever outlived the other.
            models.search.onQueryChange(query: query)
            // Arriving with nothing typed means the user wants to type.
            if query.isEmpty { isSearchPresented = true }
        }
    }
}

/// The Search screen's ViewModels, cached together under its tab's key.
final class SearchModels: ViewModelGroup {
    let search: SearchViewModel
    let actions: MediaActionsViewModel

    init(graph: IosAppGraph) {
        search = graph.searchViewModel
        actions = graph.mediaActionsViewModel
    }

    var members: [Lifecycle_viewmodelViewModel] { [search, actions] }
}

/// Search from a `SearchUiState`: the type chips over the recent searches, the searching state, no results, or the
/// results.
struct SearchContentView: View {
    let state: SearchUiState
    var nowPlaying: LibraryNowPlaying = .none
    var onSelectRecent: (String) -> Void = { _ in }
    var onRemoveRecent: (String) -> Void = { _ in }
    var onSelectAll: () -> Void = {}
    var onToggleCategory: (SearchCategory) -> Void = { _ in }
    /// Opens a result's screen.
    var onOpen: (Route) -> Void = { _ in }
    /// Plays the song results from this index.
    var onPlaySong: (Int) -> Void = { _ in }
    /// Plays a top result that isn't a song, keeping the query as a recent search.
    let onPlay: (MediaSelection) -> Void
    /// Dispatches a long-press play or queue action.
    var onAction: (MediaAction) -> Void = { _ in }

    var body: some View {
        content
            .pinnedTopBar { typeChips }
    }

    /// The type chips pinned over the content. Their own property so tests can reach them: they can't see into
    /// iOS 26's `safeAreaBar`.
    @ViewBuilder
    var typeChips: some View {
        if showsChips {
            SearchCategoryChips(selected: state.categories, onSelectAll: onSelectAll, onToggle: onToggleCategory)
                .pinnedBarBackground()
        }
    }

    /// The type chips narrow a query, so they're shown once there is one.
    private var showsChips: Bool {
        !(state.content is SearchContentRecent)
    }

    @ViewBuilder
    private var content: some View {
        switch onEnum(of: state.content) {
        case .recent(let recent):
            if recent.searches.isEmpty {
                EmptyState("Search Your Library", systemImage: "magnifyingglass", message: "Find artists, albums, songs, genres and playlists.")
            } else {
                SearchRecentList(searches: recent.searches, onSelect: onSelectRecent, onRemove: onRemoveRecent)
            }
        case .searching:
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityIdentifier("search.searching")
        case .noResults(let noResults):
            ContentUnavailableView.search(text: noResults.query)
                .accessibilityIdentifier("search.noResults")
        case .results(let results):
            SearchResultList(
                query: results.query,
                results: results.results,
                nowPlaying: nowPlaying,
                onOpen: onOpen,
                onPlaySong: onPlaySong,
                onPlay: onPlay,
                onAction: onAction
            )
        }
    }
}

/// The recent searches, newest first: a tap searches again, a swipe forgets one.
struct SearchRecentList: View {
    let searches: [String]
    let onSelect: (String) -> Void
    let onRemove: (String) -> Void

    var body: some View {
        List {
            Section {
                ForEach(searches, id: \.self) { search in
                    Button { onSelect(search) } label: {
                        HStack(spacing: Spacing.small) {
                            Image(systemName: "clock.arrow.circlepath")
                                .frame(width: IconSize.large)
                            // A text-only row: its separator starts at the title.
                            Text(search)
                                .rowSeparator(.insetToTitle)
                        }
                        .foregroundStyle(.primary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("search.recent")
                    .swipeActions(edge: .trailing) {
                        Button(role: .destructive) { onRemove(search) } label: {
                            Label("Remove", systemImage: "trash")
                        }
                    }
                }
            } header: {
                SectionHeader("Recent Searches")
                    .textCase(nil)
                    .pinnedHeader()
            }
        }
        .listStyle(.plain)
    }
}

/// The All chip, then one per type; All is on when no type is.
struct SearchCategoryChips: View {
    let selected: Set<SearchCategory>
    let onSelectAll: () -> Void
    let onToggle: (SearchCategory) -> Void

    @Environment(\.layoutTier) private var layoutTier

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Spacing.small) {
                FilterChip(title: "All", isSelected: selected.isEmpty, identifier: "searchChip.all", action: onSelectAll)
                ForEach(SearchCategory.allCases, id: \.self) { category in
                    FilterChip(title: category.title, isSelected: selected.contains(category), identifier: "searchChip.\(category.title.lowercased())") {
                        onToggle(category)
                    }
                }
            }
            .font(.subheadline.weight(.semibold))
            .padding(.horizontal, AdaptiveLayout.contentInset(layoutTier))
        }
        .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
        .padding(.vertical, Spacing.xsmall)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Result Types")
    }
}

extension SearchCategory {
    /// What one result of the group is, for the top result's label: "Artist", "Album", "Song", "Genre" or "Playlist".
    var kindLabel: String {
        switch self {
        case .artists: "Artist"
        case .albums: "Album"
        case .songs: "Song"
        case .genres: "Genre"
        case .playlists: "Playlist"
        }
    }

    var title: String {
        switch self {
        case .artists: "Artists"
        case .albums: "Albums"
        case .songs: "Songs"
        case .genres: "Genres"
        case .playlists: "Playlists"
        }
    }
}

/// The results: the best match of all first, lifted out of its group, then each group as `SearchResults.sections`
/// lays it out. See All expands a group in place, until the query changes.
struct SearchResultList: View {
    let query: String
    let results: SearchResults
    var nowPlaying: LibraryNowPlaying
    let onOpen: (Route) -> Void
    let onPlaySong: (Int) -> Void
    /// Plays a top result that isn't a song, which keeps the query as a recent search (`SearchViewModel.play`).
    let onPlay: (MediaSelection) -> Void
    let onAction: (MediaAction) -> Void
    /// The rows' items, read across the bridge once for these results.
    private let items: SearchResultItems

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.layoutTier) private var layoutTier
    /// Download and Remove Download in a song result's menu, sent through `onAction`.
    private var downloads: DetailDownloads { DetailDownloads(downloads: services.graph.offlineDownloads, send: onAction) }
    @Environment(\.appServices) private var appServices
    private var services: AppServices { appServices.required }
    @State private var expanded: SearchCategory?
    @State private var songInfo: SongInfoTarget?
    /// The song download badges, read in each song's menu so Download and Remove Download follow it.
    @Environment(\.downloadBadges) private var downloadBadges

    init(
        query: String,
        results: SearchResults,
        nowPlaying: LibraryNowPlaying = .none,
        onOpen: @escaping (Route) -> Void,
        onPlaySong: @escaping (Int) -> Void,
        onPlay: @escaping (MediaSelection) -> Void,
        onAction: @escaping (MediaAction) -> Void
    ) {
        self.query = query
        self.results = results
        self.nowPlaying = nowPlaying
        self.onOpen = onOpen
        self.onPlaySong = onPlaySong
        self.onPlay = onPlay
        self.onAction = onAction
        items = SearchResultItems(results)
    }

    var body: some View {
        List {
            if let top = results.top {
                Section {
                    topResultCard(top)
                        .rowSeparator(.none)
                } header: {
                    SectionHeader("Top Result").textCase(nil).pinnedHeader().listRowInsets(headerInsets)
                }
            }
            ForEach(results.sections(expanded: expanded), id: \.category) { section in
                Section {
                    ForEach(Int(section.from)..<Int(section.until), id: \.self) { index in
                        row(section.category, index: index).rowSeparator(.none)
                    }
                } header: {
                    header(section).textCase(nil).pinnedHeader().listRowInsets(headerInsets)
                }
            }
        }
        .listStyle(.plain)
        .listSectionSpacing(Spacing.small)
        .scrollDismissesKeyboard(.immediately)
        .onChange(of: query) { expanded = nil }
        .songInfoSheet($songInfo)
        .accessibilityIdentifier("search.results")
    }

    private var headerInsets: EdgeInsets {
        let inset = AdaptiveLayout.contentInset(layoutTier)
        return EdgeInsets(top: Spacing.tiny, leading: inset, bottom: 0, trailing: inset)
    }

    /// The best match as a card: artwork, title and "Kind · detail", and a Play button that plays it without opening
    /// it. A song has none: tapping its card already plays it.
    private func topResultCard(_ top: SearchCategory) -> some View {
        let content = SearchTopResult(top, items: items)
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.small))
            : AnyLayout(HStackLayout(spacing: Spacing.small))
        return layout {
            Button { openTop(top) } label: {
                HStack(spacing: Spacing.smallMedium) {
                    MediaRowArtwork(
                        artwork: content.artwork, mosaic: content.mosaic, size: Self.topResultArtwork,
                        placeholderSymbol: content.placeholderSymbol, playback: topPlayback(top)
                    )
                    VStack(alignment: .leading, spacing: Spacing.tiny) {
                        Text(content.title)
                            .font(.s2Headline)
                            .lineLimit(2)
                        Text(content.subtitle)
                            .textRole(.rowSubtitle)
                            .foregroundStyle(.s2TextSecondary)
                            .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 2)
                            .accessibilityIdentifier("search.topResult.subtitle")
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.pressScale)
            .accessibilityIdentifier(Self.resultIdentifier(top))
            .contextMenu { resultMenu(top, index: 0) }
            if top != .songs {
                Button { playTop(top) } label: {
                    Label("Play \(content.title)", systemImage: "play.fill").labelStyle(.iconOnly)
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.circle)
                .controlSize(.large)
                .accessibilityIdentifier("search.topResult.play")
            }
        }
        .padding(Spacing.smallMedium)
        .background(.s2SurfaceContainer)
        .clipShape(S2Shape.card)
    }

    private static let topResultArtwork: CGFloat = 64

    private static func resultIdentifier(_ category: SearchCategory) -> String {
        switch category {
        case .artists: "search.result.artist"
        case .albums: "search.result.album"
        case .songs: "search.result.song"
        case .genres: "search.result.genre"
        case .playlists: "search.result.playlist"
        }
    }

    private func topPlayback(_ category: SearchCategory) -> MediaRowPlayback {
        switch category {
        case .artists: nowPlaying.playback(albumArtist: items.artists[0])
        case .albums: nowPlaying.playback(album: items.albums[0])
        case .songs: nowPlaying.playback(song: items.songs[0])
        case .genres, .playlists: .none
        }
    }

    private func openTop(_ category: SearchCategory) {
        switch category {
        case .artists: onOpen(.albumArtist(items.artists[0]))
        case .albums: onOpen(.album(items.albums[0]))
        case .songs: onPlaySong(0)
        case .genres: onOpen(.genre(items.genres[0]))
        case .playlists: onOpen(.playlist(items.playlists[0]))
        }
    }

    private func playTop(_ category: SearchCategory) {
        switch category {
        case .artists: onPlay(MediaSelectionAlbumArtists(albumArtist: items.artists[0]))
        case .albums: onPlay(MediaSelectionAlbums(album: items.albums[0]))
        case .songs: onPlaySong(0)
        case .genres: onPlay(MediaSelectionGenres(genre: items.genres[0]))
        case .playlists: onPlay(MediaSelectionPlaylists(playlist: items.playlists[0]))
        }
    }

    @ViewBuilder
    private func header(_ section: SearchSection) -> some View {
        if section.hasMore {
            SectionHeader(expanding: section.category.title) { expanded = section.category }
        } else {
            SectionHeader(section.category.title)
        }
    }

    /// The `index`th hit of `category`'s group. Ids are the category and index, stable for a given result set.
    @ViewBuilder
    private func row(_ category: SearchCategory, index: Int) -> some View {
        switch category {
        case .artists:
            let artist = items.artists[index]
            resultLink(.albumArtist(artist), identifier: Self.resultIdentifier(category)) {
                MediaRow(
                    AlbumArtistRow.title(artist),
                    subtitle: AlbumArtistRow.subtitle(artist),
                    artwork: .albumArtist(artist),
                    placeholderSymbol: "music.mic",
                    playback: nowPlaying.playback(albumArtist: artist)
                )
            }
            .contextMenu { resultMenu(category, index: index) }
        case .albums:
            let album = items.albums[index]
            resultLink(.album(album), identifier: Self.resultIdentifier(category)) {
                AlbumRow(album: album, playback: nowPlaying.playback(album: album))
            }
            .contextMenu { resultMenu(category, index: index) }
        case .songs:
            let song = items.songs[index]
            Button { onPlaySong(index) } label: {
                SongRow(song: song, playback: nowPlaying.playback(song: song))
            }
            .buttonStyle(.pressScale)
            .accessibilityIdentifier(Self.resultIdentifier(category))
            .contextMenu { resultMenu(category, index: index) }
        case .genres:
            let genre = items.genres[index]
            resultLink(.genre(genre), identifier: Self.resultIdentifier(category)) { GenreRow(genre: genre) }
                .contextMenu { resultMenu(category, index: index) }
        case .playlists:
            let playlist = items.playlists[index]
            resultLink(.playlist(playlist), identifier: Self.resultIdentifier(category)) { PlaylistRow(playlist: playlist) }
                .contextMenu { resultMenu(category, index: index) }
        }
    }

    /// The long-press menu of the `index`th hit of `category`'s group, in its row and, for the first, the top card.
    @ViewBuilder
    private func resultMenu(_ category: SearchCategory, index: Int) -> some View {
        switch category {
        case .artists: menu(MediaSelectionAlbumArtists(albumArtist: items.artists[index]))
        case .albums: menu(MediaSelectionAlbums(album: items.albums[index]))
        case .songs:
            let song = items.songs[index]
            // Reading the song's badge rebuilds this menu when its download starts, finishes or is removed.
            let _ = downloadBadges[song.path]
            SongRowMenu(
                song: song,
                onPlayNext: { onAction(MediaActionPlayNext(selection: MediaSelectionSongs(song: $0))) },
                onAddToQueue: { onAction(MediaActionAddToQueue(selection: MediaSelectionSongs(song: $0))) },
                onExclude: { onAction(MediaActionExclude(selection: MediaSelectionSongs(song: $0))) },
                onSongInfo: { songInfo = SongInfoTarget(songID: $0.id) },
                downloads: downloads
            )
        case .genres: menu(MediaSelectionGenres(genre: items.genres[index]))
        case .playlists: menu(MediaSelectionPlaylists(playlist: items.playlists[index]))
        }
    }

    /// A row that opens `route` through `onOpen`, so the query is kept as a recent search before the push.
    private func resultLink<Label: View>(_ route: Route, identifier: String, @ViewBuilder label: () -> Label) -> some View {
        Button { onOpen(route) } label: {
            label()
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressScale)
        .accessibilityIdentifier(identifier)
    }

    @ViewBuilder
    private func menu(_ selection: MediaSelection) -> some View {
        Button("Play", systemImage: "play") { onAction(MediaActionPlay(selection: selection, position: 0)) }
        Button("Play Next", systemImage: "text.line.first.and.arrowtriangle.forward") { onAction(MediaActionPlayNext(selection: selection)) }
        Button("Add to Queue", systemImage: "text.append") { onAction(MediaActionAddToQueue(selection: selection)) }
    }
}

/// What the top result card shows for the first hit of a category: its title, "Kind · detail" and artwork.
struct SearchTopResult {
    let title: String
    let subtitle: String
    let artwork: ArtworkSource?
    let mosaic: CoverMosaic?
    let placeholderSymbol: String

    init(_ category: SearchCategory, items: SearchResultItems) {
        func subtitle(_ detail: String?) -> String { eyebrow(category.kindLabel, detail) }
        switch category {
        case .artists:
            let artist = items.artists[0]
            self.init(AlbumArtistRow.title(artist), subtitle(AlbumArtistRow.subtitle(artist)), artwork: .albumArtist(artist), symbol: "music.mic")
        case .albums:
            let album = items.albums[0]
            self.init(album.name ?? "Unknown", subtitle(album.albumArtist), artwork: .album(album))
        case .songs:
            let song = items.songs[0]
            self.init(song.name ?? "Unknown", subtitle(SongRow.credit(song, omitting: nil)), artwork: .song(song))
        case .genres:
            let genre = items.genres[0]
            let name = genre.name.trimmingCharacters(in: .whitespacesAndNewlines)
            self.init(name, subtitle(pluralized(Int(genre.songCount), .song)), mosaic: .genre(genre.name, covers: []))
        case .playlists:
            let playlist = items.playlists[0]
            self.init(playlist.name, subtitle(PlaylistRow.subtitle(playlist)), mosaic: .playlist(playlist.name, covers: []))
        }
    }

    private init(_ title: String, _ subtitle: String, artwork: ArtworkSource? = nil, mosaic: CoverMosaic? = nil, symbol: String = "music.note") {
        self.title = title
        self.subtitle = subtitle
        self.artwork = artwork
        self.mosaic = mosaic
        placeholderSymbol = symbol
    }
}

/// A `SearchResults`' hits as Swift arrays, copied once: each read of a Kotlin list from Swift copies the whole list.
struct SearchResultItems {
    static let signposter = OSSignposter(subsystem: "com.simplecityapps.shuttle", category: "Search")

    let artists: [AlbumArtist]
    let albums: [Album]
    let songs: [Song]
    let genres: [Genre]
    let playlists: [Playlist]

    init(_ results: SearchResults) {
        let interval = Self.signposter.beginInterval("Search results")
        defer { Self.signposter.endInterval("Search results", interval) }
        artists = results.artists.compactMap { $0.item }
        albums = results.albums.compactMap { $0.item }
        songs = results.songs.compactMap { $0.item }
        genres = results.genres.compactMap { $0.item }
        playlists = results.playlists.compactMap { $0.item }
    }
}
