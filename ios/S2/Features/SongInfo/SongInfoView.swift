import Shared
import SwiftUI

/// Which song's Song Info to present. Identifiable so `.sheet(item:)` can take it.
struct SongInfoTarget: Identifiable, Equatable {
    let songID: Int64
    var id: Int64 { songID }
}

extension View {
    /// Presents Song Info for `target` as a sheet. Any song menu sets its own `@State` target to open it.
    func songInfoSheet(_ target: Binding<SongInfoTarget?>) -> some View {
        sheet(item: target) { target in
            SongInfoSheet(songID: target.songID)
        }
    }
}

/// Song Info on the shared `SongInfoViewModel`, which follows the library, so a tag edit shows at once.
struct SongInfoSheet: View {
    let songID: Int64
    @Environment(\.dismiss) private var dismiss
    @Environment(\.playFromCopy) private var playFrom
    @Environment(\.appServices) private var appServices
    private var services: AppServices { appServices.required }
    /// Keeps the view model live while the sheet is up (`Navigator.songInfoPresented`); nil in previews.
    @Environment(Navigator.self) private var navigator: Navigator?

    var body: some View {
        let key = Navigator.songInfoCacheKey(songID)
        let viewModel = ViewModelCache.shared.viewModel(key) {
            services.graph.songInfoViewModelFactory.create(songId: songID)
        }
        NavigationStack {
            Observing(viewModel.uiState) { state in
                SongInfoContent(song: state.song, copies: state.copies, copyActions: copyActions(for: state.song), lyrics: state.lyrics, isLoading: state.loading)
            }
            .navigationTitle("Song Info")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                        .accessibilityIdentifier("songInfo.done")
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .onAppear { navigator?.songInfoPresented.insert(songID) }
        .onDisappear {
            navigator?.songInfoPresented.remove(songID)
            ViewModelCache.shared.remove(key)
        }
    }
}

extension SongInfoSheet {
    /// The merged song stands for its album in "Make Primary for This Album": the choice is by source, so the
    /// song's own copies carry it to every album key they share.
    fileprivate func copyActions(for song: Song?) -> SongCopyActions {
        guard let song else { return SongCopyActions() }
        let graph = services.graph
        return SongCopyActions(
            onPlay: { playFrom(song, $0) },
            onMakePrimary: { copy in Task { try? await graph.setPrimaryCopy.invoke(song: song, copy: copy) } },
            onMakeAlbumPrimary: { copy in Task { try? await graph.setAlbumPrimarySource.invoke(albumSongs: [song], provider: copy.mediaProvider) } },
            onUseAutomatic: { Task { try? await graph.clearPrimaryCopy.invoke(song: song) } }
        )
    }
}

/// The grouped sections for a song, or a placeholder while it loads or if it's gone from the library.
struct SongInfoContent: View {
    let song: Song?
    var copies: SongCopyRows?
    var copyActions = SongCopyActions()
    var lyrics: Lyrics?
    var isLoading = false

    var body: some View {
        if let song {
            let sections = SongInfoSections.make(for: song, lyrics: lyrics)
            List {
                if let copies { SongInfoCopiesSection(copies: copies, actions: copyActions) }
                ForEach(sections) { section in
                    Section {
                        ForEach(section.rows) { row in
                            SongInfoRowView(row: row)
                        }
                    } header: {
                        Text(section.title)
                            .font(.s2GroupHeader)
                            .accessibilityIdentifier("songInfo.section.\(section.title)")
                    }
                }
            }
            .listStyle(.insetGrouped)
        } else if isLoading {
            ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            EmptyState("Song Not Found", systemImage: "music.note", message: "It may have been removed from your library.")
        }
    }
}

/// A label over its value on compact widths' long values (paths), side by side otherwise; long-press copies the value.
private struct SongInfoRowView: View {
    let row: SongInfoRow

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.medium) {
                label
                Spacer(minLength: Spacing.small)
                value.multilineTextAlignment(.trailing)
            }
            VStack(alignment: .leading, spacing: Spacing.xsmall) {
                label
                value
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("songInfo.row.\(row.label)")
        .contextMenu {
            Button("Copy", systemImage: "doc.on.doc") { UIPasteboard.general.string = row.value }
        }
    }

    private var label: some View {
        VStack(alignment: .leading, spacing: Spacing.xsmall) {
            Text(row.label).font(.s2RowSubtitle).foregroundStyle(.s2TextSecondary)
            if let note = row.note {
                Text(note).font(.s2Caption).foregroundStyle(.s2TextSecondary)
            }
        }
    }

    private var value: some View {
        Text(row.value).font(.s2RowTitle).fixedSize(horizontal: false, vertical: true)
    }
}
