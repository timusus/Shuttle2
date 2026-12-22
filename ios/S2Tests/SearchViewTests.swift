import Shared
import SwiftUI
import Testing
import ViewInspector
@testable import S2

/// Search from its UiState: the recent searches, searching, no results and results states, See All, and what a tap
/// opens or plays.
@MainActor
struct SearchViewTests {
    private let query = SearchQuery.companion.parse(query: "radio")

    private func artist(_ name: String, albums: Int32, songs: Int32) -> AlbumArtist {
        AlbumArtist(
            name: name, artists: [name], albumCount: albums, songCount: songs, playCount: 0,
            groupKey: AlbumArtistGroupKey(key: name.lowercased()), mediaProviders: [.jellyfin], artworkVersion: nil, appearsOnCount: 0
        )
    }

    private func album(_ name: String, artist: String = "Radiohead") -> Album {
        Album(
            name: name, albumArtist: artist, artists: [artist], songCount: 10, duration: 0,
            year: nil, playCount: 0, lastSongPlayed: nil, lastSongCompleted: nil,
            groupKey: AlbumGroupKey(key: name.lowercased(), albumArtistGroupKey: AlbumArtistGroupKey(key: artist.lowercased()), identity: nil),
            mediaProviders: [.jellyfin], artworkVersion: nil, dateAdded: nil, albumArtistKeys: []
        )
    }

    private func results(
        artists: [AlbumArtist] = [], albums: [Album] = [], songs: [Song] = [], genres: [Genre] = [], playlists: [Playlist] = [],
        top: SearchCategory? = nil
    ) -> SearchResults {
        SearchResults(
            artists: artists.map { SearchHit(item: $0, query: query) },
            albums: albums.map { SearchHit(item: $0, query: query) },
            songs: songs.map { SearchHit(item: $0, query: query) },
            genres: genres.map { SearchHit(item: $0, query: query) },
            playlists: playlists.map { SearchHit(item: $0, query: query) },
            top: top
        )
    }

    private func state(_ content: SearchContent, categories: Set<SearchCategory> = []) -> SearchUiState {
        SearchUiState(categories: categories, content: content)
    }

    @Test func nothingTypedAndNoRecentSearchesInvitesASearch() throws {
        let sut = SearchContentView(state: state(SearchContentRecent(searches: [])), onPlay: { _ in })
        #expect((try? sut.inspect().find(text: "Search Your Library")) != nil)
        #expect((try? sut.typeChips.inspect().find(FilterChip.self)) == nil)
    }

    @Test func aRecentSearchFillsTheField() throws {
        var chosen: String?
        let sut = SearchContentView(state: state(SearchContentRecent(searches: ["radiohead", "björk"])), onSelectRecent: { chosen = $0 }, onPlay: { _ in })
        #expect((try? sut.inspect().find(text: "Recent Searches")) != nil)
        try sut.inspect().find(button: "björk").tap()
        #expect(chosen == "björk")
    }

    @Test func searchingShowsProgressAndTheTypeChips() throws {
        let sut = SearchContentView(state: state(SearchContentSearching.shared), onPlay: { _ in })
        #expect((try? sut.inspect().find(ViewType.ProgressView.self)) != nil)
        #expect(try sut.typeChips.inspect().findAll(FilterChip.self).count == 1 + SearchCategory.allCases.count)
    }

    @Test func aTypeChipToggles() throws {
        var toggled: SearchCategory?
        var all = false
        let sut = SearchContentView(
            state: state(SearchContentNoResults(query: "zzz"), categories: [.songs]),
            onSelectAll: { all = true },
            onToggleCategory: { toggled = $0 },
            onPlay: { _ in }
        )
        try sut.typeChips.inspect().find(button: "Albums").tap()
        try sut.typeChips.inspect().find(button: "All").tap()
        #expect(toggled == .albums)
        #expect(all)
    }

    @Test func noResultsNamesTheQuery() throws {
        let sut = SearchContentView(state: state(SearchContentNoResults(query: "zzz")), onPlay: { _ in })
        #expect((try? sut.inspect().find(viewWithAccessibilityIdentifier: "search.noResults")) != nil)
    }

    @Test func resultsAreSectionedWithTheTopResultFirst() throws {
        let results = results(
            artists: [artist("Radiohead", albums: 3, songs: 42), artist("Radio Dept", albums: 0, songs: 2)],
            albums: [album("OK Computer")],
            songs: TestSongs.demo,
            top: .artists
        )
        let sut = SearchContentView(state: state(SearchContentResults(query: "radio", results: results)), onPlay: { _ in })
            .environment(\.appServices, makeTestServices())
        for header in ["Top Result", "Artists", "Albums", "Songs"] {
            #expect((try? sut.inspect().find(text: header)) != nil)
        }
        #expect((try? sut.inspect().find(text: "Artist · 3 albums · 42 songs")) != nil)
        // A track-only artist (#637) counts their songs.
        #expect((try? sut.inspect().find(text: "2 songs")) != nil)
        // Songs are capped at five, with a See All; the demo has exactly five, so none.
        #expect((try? sut.inspect().find(text: "Paranoid Android")) != nil)
    }

    @Test func seeAllExpandsACappedSection() throws {
        let albums = ["A", "B", "C", "D"].map { album($0) }
        let sut = SearchResultList(query: "a", results: results(albums: albums, songs: [TestSongs.demo[0]]), onOpen: { _ in }, onPlaySong: { _ in }, onPlay: { _ in }, onAction: { _ in })
            .environment(\.appServices, makeTestServices())
        #expect((try? sut.inspect().find(text: "D")) == nil)
        #expect((try? sut.inspect().find(button: "See All")) != nil)
    }

    @Test func tappingAnArtistOrAlbumOpensItsRoute() throws {
        var opened: [Route] = []
        let radiohead = artist("Radiohead", albums: 3, songs: 42)
        let okComputer = album("OK Computer")
        let sut = SearchResultList(
            query: "radio",
            results: results(artists: [radiohead], albums: [okComputer]),
            onOpen: { opened.append($0) }, onPlaySong: { _ in }, onPlay: { _ in }, onAction: { _ in }
        )
        .environment(\.appServices, makeTestServices())
        try sut.inspect().find(text: "Radiohead").find(ViewType.Button.self, relation: .parent).tap()
        try sut.inspect().find(text: "OK Computer").find(ViewType.Button.self, relation: .parent).tap()
        #expect(opened == [.albumArtist(radiohead), .album(okComputer)])
    }

    @Test func tappingASongPlaysFromItsIndexInTheSongResults() throws {
        var played: Int?
        let sut = SearchResultList(
            query: "radio", results: results(songs: TestSongs.demo, top: .songs),
            onOpen: { _ in }, onPlaySong: { played = $0 }, onPlay: { _ in }, onAction: { _ in }
        )
        .environment(\.appServices, makeTestServices())
        try sut.inspect().find(text: "Hyperballad").find(ViewType.Button.self, relation: .parent).tap()
        #expect(played == 1)
        try sut.inspect().find(text: "Paranoid Android").find(ViewType.Button.self, relation: .parent).tap()
        #expect(played == 0)
    }

    @Test func theTopResultsPlayButtonPlaysItWithoutOpeningIt() throws {
        var selections: [MediaSelection] = []
        var played: Int?
        var opened = 0
        let artistResults = SearchResultList(
            query: "radio", results: results(artists: [artist("Radiohead", albums: 3, songs: 42)], top: .artists),
            onOpen: { _ in opened += 1 }, onPlaySong: { played = $0 }, onPlay: { selections.append($0) }, onAction: { _ in }
        )
        .environment(\.appServices, makeTestServices())
        try artistResults.inspect().find(ViewType.Button.self, where: { (try? $0.accessibilityIdentifier()) == "search.topResult.play" }).tap()
        #expect(selections.count == 1)
        #expect(played == nil)
        let songResults = SearchResultList(
            query: "radio", results: results(songs: TestSongs.demo, top: .songs),
            onOpen: { _ in opened += 1 }, onPlaySong: { played = $0 }, onPlay: { selections.append($0) }, onAction: { _ in }
        )
        .environment(\.appServices, makeTestServices())
        // A song's card has no Play button: tapping the card plays it.
        #expect((try? songResults.inspect().find(ViewType.Button.self, where: { (try? $0.accessibilityIdentifier()) == "search.topResult.play" })) == nil)
        try songResults.inspect().find(ViewType.Button.self, where: { (try? $0.accessibilityIdentifier()) == "search.result.song" }).tap()
        #expect(played == 0)
        #expect(selections.count == 1)
        #expect(opened == 0)
    }

    @Test func theTopResultsSubtitleNamesItsKindAndDetail() {
        let items = SearchResultItems(results(
            artists: [artist("Radiohead", albums: 3, songs: 42)], albums: [album("OK Computer")], songs: [TestSongs.demo[0]]
        ))
        #expect(SearchTopResult(.artists, items: items).subtitle == "Artist · 3 albums · 42 songs")
        #expect(SearchTopResult(.albums, items: items).subtitle == "Album · Radiohead")
        #expect(SearchTopResult(.songs, items: items).subtitle == "Song · Radiohead")
        let more = SearchResultItems(results(
            genres: [Genre(name: "Trip Hop", songCount: 2, duration: 0, mediaProviders: [.jellyfin])],
            playlists: [Playlist(id: 1, name: "Road Trip", songCount: 12, duration: 0, sortOrder: .position, sortDescending: false, mediaProvider: .shuttle, externalId: nil)]
        ))
        #expect(SearchTopResult(.genres, items: more).subtitle == "Genre · 2 songs")
        #expect(SearchTopResult(.playlists, items: more).subtitle == "Playlist · 12 songs")
    }
}
