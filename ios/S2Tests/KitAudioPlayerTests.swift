import Foundation
import PlaybackDecode
import PlaybackPlayer
import PlaybackRender
import PlaybackStreaming
@testable import S2
import S2Playback
import S2PlaybackTestSupport
import Shared
import Testing

/// KitAudioPlayer over a real `Player` on the package's test rig: Kotlin's calls reach the player, and the player's
/// moves reach Kotlin's listener under queue uids.
@MainActor
struct KitAudioPlayerTests {
    private let rig: PlayerTestRig<KitAudioPlayer.QueueKey>
    private let sut: KitAudioPlayer
    private let listener = RecordingListener()

    /// Songs with a negative id can't be opened, as a stream the resolver refused.
    init() {
        rig = PlayerTestRig { key in
            if key.songId < 0 { return FailingItemSource() }
            return FakeItemSource(format: PCMFormat(sampleRate: 8, channelCount: 1), frames: 80, chunkFrames: 2)
        }
        sut = KitAudioPlayer(player: rig.player)
        sut.setListener(listener: listener)
    }

    private func entries(_ uids: [Int64], failing: Set<Int64> = []) -> [IosQueueEntry] {
        uids.map { IosQueueEntry(uid: $0, songId: failing.contains($0) ? -$0 : $0) }
    }

    @Test func theWholeOrderIsFedAndPlaysFromTheIndexAsked() async {
        sut.setItems(order: entries([11, 12, 13]), currentIndex: 1, startMs: 0, playWhenReady: true)
        rig.settle()

        #expect(rig.player.items.map(\.uid) == [11, 12, 13])
        #expect(rig.player.currentIndex == 1)
        #expect(await pumpUntil { listener.lastState == "12 playing" })
    }

    @Test func anEditKeepingTheCurrentItemKeepsPlayingIt() async {
        sut.setItems(order: entries([11, 12, 13]), currentIndex: 0, startMs: 0, playWhenReady: true)
        rig.settle()
        rig.run(for: 2)

        sut.replaceItems(order: entries([13, 11, 12]), currentIndex: 1)
        rig.settle()

        #expect(rig.player.items.map(\.uid) == [13, 11, 12])
        #expect(rig.player.currentItem?.uid == 11)
        #expect(rig.player.position > 1)
        #expect(listener.transitions.isEmpty)
    }

    @Test func theNextItemJoinsAndKotlinHearsTheTransition() async {
        sut.setItems(order: entries([11, 12]), currentIndex: 0, startMs: 0, playWhenReady: true)
        rig.settle()

        rig.run(for: 12)

        #expect(rig.player.currentItem?.uid == 12)
        #expect(await pumpUntil { listener.transitions == ["12"] })
    }

    /// Kotlin drops a state report for an item that isn't its current one yet, so the arrived item's comes after.
    @Test func theArrivedItemsStateIsReportedAfterItsTransition() async {
        sut.setItems(order: entries([11, 12]), currentIndex: 0, startMs: 0, playWhenReady: true)
        rig.settle()

        rig.run(for: 12)

        #expect(await pumpUntil { listener.log.drop { $0 != "transition 12" }.contains("12 playing") })
    }

    /// The order can change between the player sending an event and its delivery on the main actor.
    @Test func aFailureDeliveredAfterANewOrderNamesTheItemThatFailed() async {
        var failureSent = false
        rig.onEvent = { if case .itemFailed = $0 { failureSent = true } }
        sut.setItems(order: entries([11, 12], failing: [12]), currentIndex: 1, startMs: 0, playWhenReady: true)
        rig.settle()
        for _ in 0 ..< 100 where !failureSent {
            rig.pump()
        }
        #expect(failureSent)

        sut.setItems(order: entries([21, 22]), currentIndex: 1, startMs: 0, playWhenReady: true)

        #expect(await pumpUntil { !listener.failures.isEmpty })
        #expect(listener.failures == ["12"])
    }

    @Test func aFailedItemIsReportedUnderItsUid() async {
        sut.setItems(order: entries([11, 12], failing: [11]), currentIndex: 0, startMs: 0, playWhenReady: true)
        rig.settle()

        #expect(await pumpUntil { listener.failures == ["11"] })
    }

    @Test func skippingOnPausedFromAFailedItemPreparesTheNext() async {
        sut.setItems(order: entries([11, 12], failing: [11]), currentIndex: 0, startMs: 0, playWhenReady: false)
        rig.settle()
        #expect(await pumpUntil { listener.failures == ["11"] })

        sut.skipToNext(playWhenReady: false)

        #expect(await pumpUntil { listener.lastState == "12 paused" })
    }

    /// #1120: the decode executor is serial, so a stale open still waiting on Kotlin would hold the skip behind it.
    @Test func aSkipWhileTheCurrentItemsResolveIsBlockedReachesTheNextAtOnce() async {
        final class Flags: @unchecked Sendable {
            var asked = false
            var openReturned = false
        }
        let flags = Flags()
        let rig = PlayerTestRig<KitAudioPlayer.QueueKey> { key in
            guard key.uid == 11 else {
                return FakeItemSource(format: PCMFormat(sampleRate: 8, channelCount: 1), frames: 80, chunkFrames: 2)
            }
            return TimeOffsetItemSource { startMs in
                // Kotlin never answers.
                ResolvingByteReader(uid: key.uid, startMs: startMs, faults: ReaderFaults()) { _, _, _ in flags.asked = true }
            }
        }
        let sut = KitAudioPlayer(player: rig.player)
        sut.setListener(listener: listener)
        sut.setItems(order: entries([11, 12]), currentIndex: 0, startMs: 0, playWhenReady: true)
        rig.settle()
        let executor = rig.executor
        DispatchQueue.global().async {
            executor.runNext()
            flags.openReturned = true
        }
        #expect(await waitUntil { flags.asked })

        sut.skipToNext(playWhenReady: true)
        rig.settle()

        #expect(await waitUntil { flags.openReturned })
        #expect(await pumpUntil(rig) { listener.lastState == "12 playing" })
    }

    private func waitUntil(_ condition: () -> Bool) async -> Bool {
        let deadline = Date().addingTimeInterval(2)
        while Date() < deadline, !condition() {
            try? await Task.sleep(nanoseconds: 10_000_000)
        }
        return condition()
    }

    @Test func movingOnPausedFromAFailedItemPreparesTheOneMovedTo() async {
        sut.setItems(order: entries([11, 12, 13], failing: [11]), currentIndex: 0, startMs: 0, playWhenReady: false)
        rig.settle()
        #expect(await pumpUntil { listener.failures == ["11"] })

        sut.skipTo(index: 2, startMs: 0, playWhenReady: false)

        #expect(await pumpUntil { listener.lastState == "13 paused" })
    }

    @Test func repeatModeIsThePlayers() {
        sut.setRepeatMode(mode: .one)
        #expect(rig.player.repeatMode == .one)
        sut.setRepeatMode(mode: .all)
        #expect(rig.player.repeatMode == .all)
        sut.setRepeatMode(mode: .off)
        #expect(rig.player.repeatMode == .off)
    }

    @Test func repeatOneReplaysTheItemAndKotlinHearsIt() async {
        sut.setItems(order: entries([11, 12]), currentIndex: 0, startMs: 0, playWhenReady: true)
        sut.setRepeatMode(mode: .one)
        rig.settle()

        rig.run(for: 12)

        #expect(rig.player.currentItem?.uid == 11)
        #expect(await pumpUntil { listener.transitions == ["11"] })
    }

    @Test func repeatAllWrapsFromTheLastItemToTheFirst() async {
        sut.setItems(order: entries([11, 12]), currentIndex: 1, startMs: 0, playWhenReady: true)
        sut.setRepeatMode(mode: .all)
        rig.settle()

        rig.run(for: 12)

        #expect(rig.player.currentItem?.uid == 11)
        #expect(await pumpUntil { listener.transitions == ["11"] })
    }

    @Test func pauseAtEndPausesOnTheNextItemAndTellsKotlin() async {
        sut.setItems(order: entries([11, 12]), currentIndex: 0, startMs: 0, playWhenReady: true)
        sut.setPauseAtEnd(enabled: true)
        rig.settle()

        rig.run(for: 12)

        #expect(await pumpUntil { !listener.pausedAtEnd.isEmpty })
        #expect(!rig.player.playWhenReady)
    }

    @Test func aSkipMadeBeforeThePauseAtEndIsHeardOfIsNotTakenForTheEnd() async {
        sut.setItems(order: entries([11, 12]), currentIndex: 0, startMs: 0, playWhenReady: true)
        sut.setPauseAtEnd(enabled: true)
        rig.settle()
        rig.run(for: 12)
        #expect(!rig.player.playWhenReady)

        // No suspension since the player paused, so its event is still to be handled.
        sut.skipTo(index: 1, startMs: 0, playWhenReady: false)
        rig.settle()
        sut.seek(positionMs: 2000)
        rig.settle()

        // Reported by an event sent after the pause's.
        #expect(await pumpUntil { listener.positions.contains("12 2000") })
        #expect(listener.pausedAtEnd.isEmpty)
    }

    @Test func pauseAtEndOfAnItemOfUnknownLengthTellsKotlin() async {
        let (rig, sut, listener) = await playingToAPauseAtTheEndOfAnItemOfUnknownLength()

        #expect(await pumpUntil(rig) { listener.pausedAtEnd == ["11"] })
        withExtendedLifetime(sut) {}
    }

    @Test func aSkipIntoAnItemOfUnknownLengthBeforeThePauseAtEndIsHeardOfIsNotTakenForTheEnd() async {
        let (rig, sut, listener) = await playingToAPauseAtTheEndOfAnItemOfUnknownLength()

        // No suspension since the player paused, so its event is still to be handled.
        sut.skipTo(index: 1, startMs: 2000, playWhenReady: false)
        rig.settle()
        sut.seek(positionMs: 5000)

        // The item refuses the seek, reported by an event sent after the pause's.
        #expect(await pumpUntil(rig) { listener.positions.contains { $0.hasPrefix("12 ") } })
        #expect(listener.pausedAtEnd.isEmpty)
    }

    /// Returns without suspending once the player has paused at the end of item 11, with 12 after it.
    private func playingToAPauseAtTheEndOfAnItemOfUnknownLength() async
        -> (PlayerTestRig<KitAudioPlayer.QueueKey>, KitAudioPlayer, RecordingListener) {
        let rig = PlayerTestRig<KitAudioPlayer.QueueKey> { _ in UnseekableItemSource() }
        let sut = KitAudioPlayer(player: rig.player)
        let listener = RecordingListener()
        sut.setListener(listener: listener)
        sut.setItems(order: entries([11, 12]), currentIndex: 0, startMs: 0, playWhenReady: true)
        sut.setPauseAtEnd(enabled: true)
        rig.settle()
        #expect(await pumpUntil(rig) { listener.lastState == "11 playing" })
        rig.run(for: 12)
        #expect(!rig.player.playWhenReady)
        #expect(rig.player.duration == nil)
        return (rig, sut, listener)
    }

    @Test func aMediaServicesResetRecoversPaused() async {
        sut.setItems(order: entries([11, 12]), currentIndex: 0, startMs: 0, playWhenReady: true)
        rig.settle()
        rig.run(for: 1)
        #expect(await pumpUntil { listener.lastState == "11 playing" })

        // iOS tells the session and the output alike.
        rig.session.mediaServicesReset()
        rig.output.injectReset()
        rig.pump()

        #expect(await pumpUntil { listener.lastState == "11 paused" })
    }

    @Test func positionsAreMillisecondsForKotlin() async {
        sut.setItems(order: entries([11]), currentIndex: 0, startMs: 2000, playWhenReady: false)
        rig.settle()

        #expect(sut.positionMs() == 2000)
        // The duration is known once the source opens.
        #expect(await pumpUntil { sut.durationMs() == 10000 })
    }

    @Test func positionAndDurationCanBeReadOffTheMainThread() async {
        sut.setItems(order: entries([11]), currentIndex: 0, startMs: 2000, playWhenReady: false)
        rig.settle()

        // What the player last published on the main thread, so read once that has run.
        nonisolated(unsafe) let sut = sut
        let offMain = {
            nonisolated(unsafe) var read = ""
            let done = DispatchSemaphore(value: 0)
            Thread {
                read = "\(sut.positionMs()) \(sut.durationMs())"
                done.signal()
            }.start()
            done.wait()
            return read
        }

        #expect(await pumpUntil { offMain() == "2000 10000" })
    }

    /// A seek the item can't take is answered with where it stayed, so Kotlin's optimistic progress snaps back.
    @Test func aRefusedSeekReportsThePositionItStayedAt() async {
        let rig = PlayerTestRig<KitAudioPlayer.QueueKey> { _ in UnseekableItemSource() }
        let sut = KitAudioPlayer(player: rig.player)
        let listener = RecordingListener()
        sut.setListener(listener: listener)
        // Paused, so no progress tick reports the position instead.
        sut.setItems(order: entries([11]), currentIndex: 0, startMs: 0, playWhenReady: false)
        rig.settle()
        #expect(await pumpUntil(rig) { rig.player.isLive })
        let before = listener.positions.count

        sut.seek(positionMs: 5000)

        #expect(await pumpUntil(rig) { listener.positions.dropFirst(before) == ["11 0"] })
    }

    /// An item of samples 0, 1, 2, 3 at a real rate (the limiter's lookahead is milliseconds): off, the limiter holds
    /// it under its ceiling; on, flat at −12 dB, it plays at a quarter, under the ceiling and so untouched.
    @Test func theEqualizerSettingsReachTheProcessorsThePlayerRuns() async {
        let rig = PlayerTestRig<KitAudioPlayer.QueueKey> { _ in
            FakeItemSource(format: PCMFormat(sampleRate: 8000, channelCount: 1), frames: 4, chunkFrames: 4)
        }
        let sut = KitAudioPlayer(player: rig.player)
        let equalizer = makeTestGraph(audioPlayer: sut).equalizerViewModel
        let listener = RecordingListener()
        sut.setListener(listener: listener)
        let ceiling: Float = 0.988554 // −0.1 dBFS
        func playToTheEnd() async -> [Float] {
            let before = rig.output.enqueues.count
            sut.setItems(order: entries([11]), currentIndex: 0, startMs: 0, playWhenReady: true)
            rig.settle()
            rig.run(for: 1)
            #expect(await pumpUntil(rig) { listener.lastState == "11 ended" })
            return rig.output.enqueues.dropFirst(before).flatMap(\.samples)
        }

        equalizer.onEnabledChange(enabled: false)
        let off = await playToTheEnd()
        #expect(off.count == 4)
        #expect(off.allSatisfy { $0 <= ceiling })
        #expect(off.contains { $0 > 0.9 })

        equalizer.onPreampGainChange(gainDb: -12)
        equalizer.onEnabledChange(enabled: true)
        let on = await playToTheEnd()
        #expect(on.count == 4)
        for (index, sample) in on.enumerated() {
            #expect(abs(sample - 0.251189 * Float(index)) < 1e-4)
        }
    }

    // MARK: - With the Kotlin controller

    /// A graph whose controller drives `sut`; its listener replaces the test's.
    private func queue(
        _ songs: [Song],
        playWhenReady: Bool = true,
        loaded: @escaping (Any?) -> Void = { _ in }
    ) async throws -> IosPlayerController {
        let controller = makeTestGraph(audioPlayer: sut).playerController
        _ = try await controller.queueOperations.setQueue(songs: songs, shuffleSongs: nil, position: 0, context: PlayContextNone.shared)
        controller.load(seekPosition: nil, skipUnloadable: true, playWhenReady: playWhenReady) { loaded($0) }
        return controller
    }

    private func currentSongId(_ controller: IosPlayerController) -> Int64? {
        controller.queueOperations.queueStateFlow.value.currentItem?.song.id
    }

    @Test func aShuffleToggleHandsOverTheNewOrderAndKeepsTheCurrentItem() async throws {
        let controller = try await queue(TestSongs.demo)
        #expect(await pumpUntil { rig.player.items.map(\.songId) == [1, 2, 3, 4, 5] && rig.player.isPlaying })
        rig.run(for: 1)
        let playing = try #require(rig.player.currentItem)

        try await controller.queueOperations.toggleShuffleMode()

        let shuffled = controller.queueOperations.queueStateFlow.value.items.map(\.uid)
        #expect(await pumpUntil { rig.player.items.map(\.uid) == shuffled })
        #expect(rig.player.currentItem == playing)
        #expect(rig.player.position >= 1)
    }

    @Test func failedSongsAreSkippedForTheNextThatPlays() async throws {
        let controller = try await queue([failing(1), failing(2), TestSongs.demo[2]])

        // A wait per skip, as in the test below.
        #expect(await pumpUntil { [-2, 3].contains(currentSongId(controller)) })
        #expect(await pumpUntil { currentSongId(controller) == 3 && rig.player.isPlaying })
        #expect(rig.player.currentItem?.songId == 3)
    }

    @Test func aPausedLoadSkipsAFailedSongAndCompletesPausedOnTheNext() async throws {
        var completed = false
        let controller = try await queue([failing(1), TestSongs.demo[1]], playWhenReady: false) { _ in completed = true }

        #expect(await pumpUntil { completed })
        #expect(currentSongId(controller) == 2)
        #expect(controller.playbackStateFlow.value is Shared.PlaybackState.Paused)
    }

    /// A paused load buffers until its item opens: it isn't ready before then, so a failure to open fails the load.
    @Test func aPausedLoadOfASongThatCantOpenFails() async throws {
        var result: Any?
        var completed = false
        _ = try await queue([failing(1)], playWhenReady: false) { result = $0; completed = true }

        #expect(await pumpUntil { completed })
        let outcome = "\(result ?? "nil")"
        #expect(outcome.contains("Failure"), "completed with \(outcome)")
    }

    @Test func skippingStopsAfterTheCapOfFailuresInARow() async throws {
        let cap = 15 // PlaybackPolicy.MAX_LOAD_ATTEMPTS
        let controller = try await queue((1 ... cap).map { failing(Int64($0)) } + [TestSongs.demo[0]])

        // A wait per failure, so a slow host stretches each step rather than failing one budget for all of them.
        for id in 1 ... cap {
            #expect(await pumpUntil { (currentSongId(controller) ?? 0) <= -Int64(id) })
        }
        #expect(await pumpUntil { controller.playbackStateFlow.value is Shared.PlaybackState.Paused })
        rig.run(for: 2)
        #expect(currentSongId(controller) == -Int64(cap))
        #expect(!rig.player.isPlaying)
    }

    private func failing(_ id: Int64) -> Song {
        TestSongs.song(-id, "Unplayable \(id)", artist: "Nobody", album: "Nowhere", durationMs: 10_000)
    }

    /// Pumps the rig (decodes and transport events) until `condition` holds, letting Kotlin's main-queue work run.
    private func pumpUntil(_ timeout: TimeInterval = 10, _ condition: () -> Bool) async -> Bool {
        await pumpUntil(rig, timeout, condition)
    }

    private func pumpUntil(
        _ rig: PlayerTestRig<KitAudioPlayer.QueueKey>,
        _ timeout: TimeInterval = 10,
        _ condition: () -> Bool
    ) async -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            rig.pump()
            if condition() { return true }
            try? await Task.sleep(nanoseconds: 20_000_000)
        }
        return condition()
    }
}

/// The decode thread's open while Kotlin is still resolving the stream: a seek or skip interrupts it there.
struct IosFailureKindTests {
    @Test func `each engine category maps to the kind Kotlin acts on`() {
        #expect(IosFailureKind.of(.malformed, readerFault: nil) == .undecodable)
        #expect(IosFailureKind.of(.unsupported, readerFault: nil) == .undecodable)
        #expect(IosFailureKind.of(.http(status: 404), readerFault: .other) == .httpNotFound)
        #expect(IosFailureKind.of(.http(status: 410), readerFault: .other) == .httpNotFound)
        #expect(IosFailureKind.of(.http(status: 500), readerFault: .other) == .other)
        #expect(IosFailureKind.of(.http(status: 401), readerFault: .other) == .refused)
        #expect(IosFailureKind.of(.http(status: 403), readerFault: .other) == .refused)
        #expect(IosFailureKind.of(.network, readerFault: .other) == .connection)
        #expect(IosFailureKind.of(.cancelled, readerFault: nil) == .other)
        #expect(IosFailureKind.of(.internal, readerFault: nil) == .other)
    }

    @Test func `only a file that is gone marks the copy missing`() {
        #expect(IosFailureKind.of(.io, readerFault: .fileGone) == .missing)
        #expect(IosFailureKind.of(.io, readerFault: .other) == .other)
        #expect(IosFailureKind.of(.io, readerFault: nil) == .other)
    }

    @Test func `a stream cut short or a page served for audio does not mark the copy`() {
        #expect(IosFailureKind.of(.malformed, readerFault: .other) == .other)
        #expect(IosFailureKind.of(.unsupported, readerFault: .other) == .other)
    }
}

@MainActor
struct ResolvingByteReaderTests {
    private final class Box: @unchecked Sendable {
        var error: Error?
        var done = false
        var asked = 0
        var askedAtMs: Int64?
        var answer: ((IosStream?, String?) -> Void)?
    }

    private let box = Box()
    private let faults = ReaderFaults()

    private func reader(startMs: Int64 = 0) -> ResolvingByteReader {
        ResolvingByteReader(uid: 7, startMs: startMs, faults: faults) { [box] _, startMs, completion in
            box.asked += 1
            box.askedAtMs = startMs
            box.answer = completion
        }
    }

    private func readOnDecodeThread(_ reader: ResolvingByteReader) {
        box.done = false
        DispatchQueue.global().async { [box] in
            var byte: UInt8 = 0
            do { _ = try reader.read(into: &byte, maxLength: 1) } catch { box.error = error }
            box.done = true
        }
    }

    private func waitUntil(_ condition: () -> Bool) async -> Bool {
        let deadline = Date().addingTimeInterval(5)
        while Date() < deadline, !condition() {
            try? await Task.sleep(nanoseconds: 10_000_000)
        }
        return condition()
    }

    @Test func anInterruptEndsAnOpenWaitingOnTheResolve() async {
        let sut = reader()
        readOnDecodeThread(sut)
        #expect(await waitUntil { box.asked == 1 })

        sut.interrupt()

        #expect(await waitUntil { box.done })
        #expect(box.error as? StreamByteReaderError == .interrupted)
        #expect(faults.take(7) == nil)
        sut.cancel()
    }

    @Test func aLocalFileThatIsGoneIsNotedAsGone() async {
        let sut = reader()
        readOnDecodeThread(sut)
        #expect(await waitUntil { box.asked == 1 })

        box.answer?(stream(url: "file:///nonexistent/s2-gone.flac"), nil)

        #expect(await waitUntil { box.done })
        #expect(box.error != nil)
        #expect(faults.take(7) == .fileGone)
    }

    @Test func aLocalFileThatIsThereButFailsIsNotNotedAsGone() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let sut = reader()
        readOnDecodeThread(sut)
        #expect(await waitUntil { box.asked == 1 })

        // A directory opens but cannot be read: an I/O fault of a path that is there.
        box.answer?(stream(url: directory.absoluteString), nil)

        #expect(await waitUntil { box.done })
        #expect(box.error != nil)
        #expect(faults.take(7) == .other)
    }

    @Test func anOpenAfterTheInterruptIsClearedWaitsOnTheSameResolve() async {
        let sut = reader()
        readOnDecodeThread(sut)
        #expect(await waitUntil { box.asked == 1 })
        sut.interrupt()
        #expect(await waitUntil { box.done })

        sut.clearInterrupt()
        readOnDecodeThread(sut)
        try? await Task.sleep(nanoseconds: 50_000_000)
        #expect(!box.done)
        box.answer?(nil, "refused")

        #expect(await waitUntil { box.done })
        #expect(box.error as? StreamByteReaderError == .failed(StreamFailure(.internal, detail: "refused")))
        #expect(box.asked == 1)
    }

    @Test func aTranscodeReOpenedPartwayAsksThereAndNamesTheWholeSongsDuration() async {
        let sut = reader(startMs: 90_000)
        readOnDecodeThread(sut)
        #expect(await waitUntil { box.asked == 1 })

        box.answer?(stream(bitrateKbps: 128, sizeBytes: -1, durationMs: 110_000, transcoded: true), nil)

        #expect(await waitUntil { box.done })
        #expect(box.askedAtMs == 90_000)
        #expect(sut.transcodeDurationMs == 200_000)
        sut.cancel()
    }

    @Test func aTranscodeOfUnknownDurationIsStillATranscode() async {
        let sut = reader()
        readOnDecodeThread(sut)
        #expect(await waitUntil { box.asked == 1 })

        box.answer?(stream(bitrateKbps: 128, sizeBytes: -1, durationMs: -1, transcoded: true), nil)

        #expect(await waitUntil { box.done })
        #expect(sut.transcodeDurationMs == -1)
        sut.cancel()
    }

    @Test func aStreamServedAsStoredIsNoTranscode() async {
        let sut = reader()
        readOnDecodeThread(sut)
        #expect(await waitUntil { box.asked == 1 })

        box.answer?(stream(bitrateKbps: 128, sizeBytes: 8_000_000, durationMs: 200_000), nil)

        #expect(await waitUntil { box.done })
        #expect(sut.transcodeDurationMs == nil)
        sut.cancel()
    }

    @Test func aStreamOnAnExpensiveNetworkDownloadsAMinuteAtTheLibrarysBitrateAhead() {
        #expect(ResolvingByteReader.readAhead(stream(bitrateKbps: 128, sizeBytes: 8_000_000, durationMs: 200_000)) == GrowingFileReadAhead(bytes: 960_000))
        #expect(ResolvingByteReader.readAhead(stream(bitrateKbps: -1, sizeBytes: 6_000_000, durationMs: 240_000)) == GrowingFileReadAhead(bytes: 1_500_000))
        #expect(ResolvingByteReader.readAhead(stream(bitrateKbps: -1, sizeBytes: -1, durationMs: -1)) == GrowingFileReadAhead(bytes: 2_400_000))
    }

    private func stream(
        url: String = "https://example.com/a.flac", bitrateKbps: Int32 = 0, sizeBytes: Int64 = -1, durationMs: Int64 = -1, transcoded: Bool = false
    ) -> IosStream {
        IosStream(
            url: url, headers: [:], replayGainTrackDb: nil, replayGainAlbumDb: nil, opensAtPosition: true, transcoded: transcoded,
            bitrateKbps: bitrateKbps, sizeBytes: sizeBytes, durationMs: durationMs
        )
    }
}

/// An item that can't be opened, as a stream the resolver refused.
private final class FailingItemSource: ItemSource, @unchecked Sendable {
    struct Refused: Error {}

    func begin(epoch _: UInt64) {}
    func open() throws -> PCMFormat { throw Refused() }
    var frameCount: Int64? { nil }
    func seek(toFrame _: Int64) throws -> Int64 { throw Refused() }
    func nextChunk() throws -> [Float]? { throw Refused() }
    func interrupt(through _: UInt64) {}
    func release() {}
}

/// An item with no known length, as a live stream: the player refuses a seek in it.
private final class UnseekableItemSource: ItemSource, @unchecked Sendable {
    private let inner = FakeItemSource(format: PCMFormat(sampleRate: 8, channelCount: 1), frames: 80, chunkFrames: 2)

    func begin(epoch: UInt64) { inner.begin(epoch: epoch) }
    func open() throws -> PCMFormat { try inner.open() }
    var frameCount: Int64? { nil }
    func seek(toFrame frame: Int64) throws -> Int64 { try inner.seek(toFrame: frame) }
    func nextChunk() throws -> [Float]? { try inner.nextChunk() }
    func interrupt(through epoch: UInt64) { inner.interrupt(through: epoch) }
    func release() { inner.release() }
}

private final class RecordingListener: NSObject, IosAudioPlayerListener {
    var lastState: String?
    var transitions: [String] = []
    var failures: [String] = []
    var pausedAtEnd: [String] = []
    var positions: [String] = []
    /// States and transitions in the order they were reported.
    var log: [String] = []

    func onStateChanged(trackId: String, state: IosAudioPlayerState) {
        lastState = "\(trackId) \(state.name.lowercased())"
        log.append(lastState!)
    }

    func onTransition(trackId: String) {
        transitions.append(trackId)
        log.append("transition \(trackId)")
    }

    func onFailed(trackId: String, kind _: IosFailureKind, message _: String) { failures.append(trackId) }
    func onPosition(trackId: String, positionMs: Int64) { positions.append("\(trackId) \(positionMs)") }
    func onPausedAtEnd(trackId: String) { pausedAtEnd.append(trackId) }
}
