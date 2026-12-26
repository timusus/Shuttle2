import Foundation
import Shared
import SwiftUI
import Testing
import ViewInspector
@testable import S2

@MainActor
@Observable
private final class QueueHandOver {
    var showQueue = false
    var shownQueue = false
    var notice: PlayerNotice?

    init(notice: PlayerNotice) { self.notice = notice }
}

/// The root overlay as `NowPlayingContent` binds it: nothing to show while the queue is open.
private struct QueueHandOverView: View {
    @Bindable var model: QueueHandOver

    var body: some View {
        Color.clear
            .playerNotice(model.showQueue ? .constant(nil) : $model.notice)
            .onChange(of: model.showQueue) { _, shown in model.shownQueue = shown }
    }
}

/// How Now Playing turns the shared `PlayerViewModel`'s one-shot events into a notice or a screen to open.
@MainActor
struct PlayerEventOutcomeTests {
    private func resolve(
        _ event: any PlayerUiEvent,
        undoClearQueue: @escaping () -> Void = {},
        undoRemoveQueueItem: @escaping (Int64) -> Void = { _ in },
        dismissQueueItemRemoval: @escaping (Int64) -> Void = { _ in },
        send: @escaping (any MediaAction) -> Void = { _ in }
    ) -> PlayerEventOutcome? {
        PlayerEventOutcome.resolve(event, undoClearQueue: undoClearQueue, undoRemoveQueueItem: undoRemoveQueueItem, dismissQueueItemRemoval: dismissQueueItemRemoval, send: send)
    }

    private func notice(_ outcome: PlayerEventOutcome?) throws -> PlayerNotice {
        guard case .notice(let notice) = outcome else {
            Issue.record("Expected a notice, got \(String(describing: outcome))")
            throw CancellationError()
        }
        return notice
    }

    private var selection: any MediaSelection { MediaSelectionSongs(song: TestSongs.demo[0]) }

    @Test func aClearedQueueOffersUndo() throws {
        var undone = false
        let result = try notice(resolve(PlayerUiEventQueueCleared(songCount: 5), undoClearQueue: { undone = true }))
        #expect(result.message == "Queue cleared")
        #expect(result.actionTitle == "Undo")
        result.action?()
        #expect(undone)
    }

    @Test func aRemovedItemOffersUndo() throws {
        var undone: Int64?
        var dismissed: Int64?
        let result = try notice(resolve(PlayerUiEventQueueItemRemoved(removalId: 7), undoRemoveQueueItem: { undone = $0 }, dismissQueueItemRemoval: { dismissed = $0 }))
        #expect(result.message == "Removed from queue")
        result.action?()
        #expect(undone == 7)
        result.onDismiss?()
        #expect(dismissed == 7)
    }

    /// Hosted, so SwiftUI delivers the overlay's changes as it does on screen.
    @Test func handingTheNoticeToTheQueueAndBackDoesNotDismissIt() async {
        var dismissed = 0
        let model = QueueHandOver(notice: PlayerNotice(message: "Removed from queue", onDismiss: { dismissed += 1 }))
        ViewHosting.host(view: QueueHandOverView(model: model))
        defer { ViewHosting.expel() }
        for showQueue in [true, false] {
            model.showQueue = showQueue
            #expect(await waitUntil { model.shownQueue == showQueue })
            await drainMainQueue()
        }
        #expect(dismissed == 0)
    }

    @Test func aReplacedOrClearedNoticeIsDismissedOnce() {
        var dismissed: [String] = []
        func named(_ name: String) -> PlayerNotice { PlayerNotice(message: name, onDismiss: { dismissed.append(name) }) }
        var slot = PlayerNoticeSlot(notice: named("first"))

        slot.notice = named("second")
        #expect(dismissed == ["first"])
        slot.notice = nil
        slot.notice = nil
        #expect(dismissed == ["first", "second"])
    }

    @Test func undoRunsBeforeItsNoticeIsDismissed() throws {
        var calls: [String] = []
        var slot = PlayerNoticeSlot(notice: PlayerNotice(
            message: "Removed from queue", actionTitle: "Undo",
            action: { calls.append("undo") }, onDismiss: { calls.append("dismiss") }
        ))
        let banner = PlayerNoticeBanner(notice: try #require(slot.notice)) { slot.notice = nil }

        try banner.inspect().find(button: "Undo").tap()

        #expect(calls == ["undo", "dismiss"])
    }

    @Test func anActionMessageShowsItsTextAndSendsItsSnackbarAction() throws {
        var sent: [any MediaAction] = []
        let undo = MediaActionInclude(selection: selection)
        let event = PlayerUiEventMediaActionDone(
            result: MediaActionResultMessage(
                message: MediaActionMessageExcluded(songCount: 1),
                action: SnackbarAction(label: .undo, action: undo)
            )
        )
        let result = try notice(resolve(event, send: { sent.append($0) }))
        #expect(result.message == "1 song excluded")
        #expect(result.actionTitle == "Undo")
        result.action?()
        #expect(sent.count == 1)
        #expect(sent.first as? MediaActionInclude == undo)
    }

    /// The Library's song lists get `MediaActionsViewModel`'s results directly, not as a player event: an Exclude
    /// there shows the same notice, its Undo sent back as the Include (#650).
    @Test func aListsExcludeResultShowsTheSameNoticeWithUndo() throws {
        var sent: [any MediaAction] = []
        let undo = MediaActionInclude(selection: selection)
        let result = MediaActionResultMessage(message: MediaActionMessageExcluded(songCount: 1), action: SnackbarAction(label: .undo, action: undo))
        guard case .notice(let shown) = PlayerEventOutcome.resolve(result, send: { sent.append($0) }) else {
            Issue.record("expected a notice")
            return
        }
        #expect(shown.message == "1 song excluded")
        #expect(shown.actionTitle == "Undo")
        shown.action?()
        #expect(sent.first as? MediaActionInclude == undo)
    }

    @Test func aMessageWithoutAnActionHasNoButton() throws {
        let event = PlayerUiEventMediaActionDone(
            result: MediaActionResultMessage(message: MediaActionMessageAddedToPlaylist(playlistName: "Road Trip", songCount: 1), action: nil)
        )
        let result = try notice(resolve(event))
        #expect(result.message == "1 song added to Road Trip")
        #expect(result.actionTitle == nil)
    }

    @Test func goToAlbumAndArtistOpenTheirScreens() {
        let album = Album(
            name: "OK Computer", albumArtist: "Radiohead", artists: ["Radiohead"], songCount: 1, duration: 0,
            year: nil, playCount: 0, lastSongPlayed: nil, lastSongCompleted: nil,
            groupKey: AlbumGroupKey(key: "ok computer", albumArtistGroupKey: AlbumArtistGroupKey(key: "radiohead"), identity: nil),
            mediaProviders: [.shuttle], artworkVersion: nil, dateAdded: nil, albumArtistKeys: []
        )
        let artist = AlbumArtist(
            name: "Radiohead", artists: ["Radiohead"], albumCount: 1, songCount: 1, playCount: 0,
            groupKey: AlbumArtistGroupKey(key: "radiohead"), mediaProviders: [.shuttle], artworkVersion: nil, appearsOnCount: 0
        )
        let toAlbum = resolve(PlayerUiEventMediaActionDone(result: MediaActionResultNavigate(target: NavigationTargetAlbum(album: album))))
        let toArtist = resolve(PlayerUiEventMediaActionDone(result: MediaActionResultNavigate(target: NavigationTargetAlbumArtist(albumArtist: artist))))
        guard case .open(let albumRoute) = toAlbum, case .open(let artistRoute) = toArtist else {
            Issue.record("Expected routes")
            return
        }
        #expect(albumRoute == Route.album(album))
        #expect(artistRoute == Route.albumArtist(artist))
    }

    @Test func aSilentResultShowsNothing() {
        #expect(resolve(PlayerUiEventMediaActionDone(result: MediaActionResultNone.shared)) == nil)
    }

    @Test func messagesUseAndroidsWording() {
        #expect(MediaActionText.notice(for: MediaActionMessageAddedToPlaylist(playlistName: "Mix", songCount: 3)) == "3 songs added to Mix")
        #expect(MediaActionText.notice(for: MediaActionMessageAlreadyInPlaylist(playlistName: "Mix", duplicateCount: 2)) == "2 already in Mix")
        #expect(MediaActionText.notice(for: MediaActionMessageAddedToFavourites(songCount: 1)) == "1 song added to Favorites")
        #expect(MediaActionText.notice(for: MediaActionMessageExcluded(songCount: 2)) == "2 songs excluded")
        #expect(MediaActionText.title(for: .addAnyway) == "Add Anyway")
    }
}
