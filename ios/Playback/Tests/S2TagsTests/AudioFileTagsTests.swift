import XCTest
@testable import S2Tags
import S2PlaybackTestSupport

/// The local library's tag reader (#590): the `tagged*` fixtures were written by the ffmpeg CLI, each in the
/// spelling its container uses (ID3 frames, MP4 atoms, Vorbis comments on FLAC's header and on Opus's stream).
final class AudioFileTagsTests: XCTestCase {
    private func read(_ name: String, _ ext: String) throws -> AudioFileTags {
        let url = try XCTUnwrap(LoopbackMediaServer.fixtureURL(name, withExtension: ext))
        return try XCTUnwrap(AudioFileTags.read(fileAt: url))
    }

    // Each container's tags arrive raw, as libavformat names them; the Kotlin FfmpegTagsTest maps these same tags.

    func testID3InMP3() throws {
        let tags = try read("tagged", "mp3")
        XCTAssertEqual(tags.value("title"), "Tagged Chirp")
        XCTAssertEqual(tags.value("artist"), "Artist A; Artist B")
        XCTAssertEqual(tags.value("album_artist"), "The Album Artist")
        XCTAssertEqual(tags.value("track"), "3/12")
        XCTAssertEqual(tags.value("date"), "1997-05-21")
        XCTAssertEqual(tags.value("REPLAYGAIN_TRACK_GAIN"), "-6.50 dB")
        XCTAssertEqual(tags.value("compilation"), "1")
        XCTAssertEqual(tags.codec, "mp3")
        XCTAssertEqual(tags.sampleRate, 44100)
        XCTAssertNotNil(tags.durationMs)
        XCTAssertNotNil(tags.bitRateKbps)
    }

    func testVorbisCommentsInFLAC() throws {
        let tags = try read("tagged", "flac")
        XCTAssertEqual(tags.value("title"), "Tagged Tone")
        XCTAssertEqual(tags.value("DATE"), "2004")
        XCTAssertEqual(tags.value("REPLAYGAIN_ALBUM_GAIN"), "+1.25 dB")
        XCTAssertEqual(tags.value("MUSICBRAINZ_TRACKID"), "11111111-2222-3333-4444-555555555555")
        XCTAssertEqual(tags.codec, "flac")
        XCTAssertEqual(tags.bitDepth, 16)
        XCTAssertEqual(tags.channelCount, 2)
    }

    func testStreamTagsInOpus() throws {
        let tags = try read("tagged", "opus")
        XCTAssertEqual(tags.value("title"), "Tagged Opus")
        XCTAssertEqual(tags.value("track"), "1/9")
        XCTAssertEqual(tags.codec, "opus")
        XCTAssertNotNil(tags.durationMs)
    }

    func testAtomsInMP4() throws {
        let tags = try read("tagged-alac", "m4a")
        XCTAssertEqual(tags.value("title"), "Tagged Alac")
        XCTAssertEqual(tags.value("album_artist"), "Alac Album Artist")
        XCTAssertEqual(tags.value("track"), "4/10")
        XCTAssertEqual(tags.value("date"), "2011")
        XCTAssertEqual(tags.codec, "alac")
    }

    func testOriginalReleaseDateInID3() throws {
        // TDRC=2017 (the remaster) with TDOR=2002, as ffmpeg wrote them: TDOR comes through under its frame id.
        let tags = try read("reissue", "mp3")
        XCTAssertEqual(tags.value("date"), "2017")
        XCTAssertEqual(tags.value("TDOR"), "2002")
    }

    func testUntaggedFileHasPropertiesOnly() throws {
        let tags = try read("tone-44k", "aiff")
        XCTAssertEqual(tags.tags, [])
        XCTAssertEqual(tags.bitDepth, 16)
        XCTAssertEqual(tags.sampleRate, 44100)
    }

    func testEmbeddedPictures() throws {
        for (name, ext) in [("tagged", "mp3"), ("tagged", "flac"), ("tagged-alac", "m4a")] {
            let url = try XCTUnwrap(LoopbackMediaServer.fixtureURL(name, withExtension: ext))
            let picture = try XCTUnwrap(AudioFileTags.embeddedPicture(fileAt: url), "\(name).\(ext)")
            XCTAssertEqual(Array(picture.prefix(4)), [0x89, 0x50, 0x4E, 0x47], "\(name).\(ext) is the PNG cover")
        }
        let untagged = try XCTUnwrap(LoopbackMediaServer.fixtureURL("tagged", withExtension: "opus"))
        XCTAssertNil(AudioFileTags.embeddedPicture(fileAt: untagged))
    }

    func testNotAudio() {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("not-audio-\(UUID()).mp3")
        try? Data("hello".utf8).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        XCTAssertNil(AudioFileTags.read(fileAt: url))
        XCTAssertNil(AudioFileTags.read(fileAt: URL(fileURLWithPath: "/nonexistent/file.flac")))
    }

    // MARK: iTunes classical atoms, which libavformat's mov demuxer drops

    private static let classicalKeys = ["work", "movementname", "movementnumber", "movementtotal", "showmovement"]

    private func be32(_ value: Int) -> [UInt8] {
        [UInt8((value >> 24) & 0xFF), UInt8((value >> 16) & 0xFF), UInt8((value >> 8) & 0xFF), UInt8(value & 0xFF)]
    }

    private func atom(_ type: [UInt8], _ payload: [UInt8]) -> [UInt8] {
        be32(payload.count + 8) + type + payload
    }

    /// An `ilst` item: its `data` child carries a type flag (1 = UTF-8, 21 = big-endian integer) and a locale.
    private func item(_ type: [UInt8], flag: UInt8, _ value: [UInt8]) -> [UInt8] {
        atom(type, atom(Array("data".utf8), [0, 0, 0, flag, 0, 0, 0, 0] + value))
    }

    private let wrk: [UInt8] = [0xA9] + Array("wrk".utf8)
    private let mvn: [UInt8] = [0xA9] + Array("mvn".utf8)
    private let mvi: [UInt8] = [0xA9] + Array("mvi".utf8)
    private let mvc: [UInt8] = [0xA9] + Array("mvc".utf8)

    private func classicalItems() -> [UInt8] {
        item(wrk, flag: 1, Array("Symphony No. 5".utf8))
            + item(mvn, flag: 1, Array("Allegro con brio".utf8))
            + item(mvi, flag: 21, [0, 1])
            + item(mvc, flag: 21, [0, 4])
            + item(Array("shwm".utf8), flag: 21, [1])
    }

    /// The untagged AAC fixture (its `moov` is the last atom, so appending inside it moves no sample offsets) with
    /// `extra` appended inside it.
    private func m4a(withMoovAppending extra: [UInt8]) throws -> URL {
        let source = try XCTUnwrap(LoopbackMediaServer.fixtureURL("chirp-44k-aac", withExtension: "m4a"))
        var bytes = [UInt8](try Data(contentsOf: source))
        var offset = 0
        var moov: Int?
        while offset + 8 <= bytes.count {
            let size = Int(bytes[offset]) << 24 | Int(bytes[offset + 1]) << 16 | Int(bytes[offset + 2]) << 8 | Int(bytes[offset + 3])
            if Array(bytes[(offset + 4)..<(offset + 8)]) == Array("moov".utf8) { moov = offset }
            guard size >= 8 else { break }
            offset += size
        }
        let start = try XCTUnwrap(moov)
        XCTAssertEqual(start + Int(bytes[start]) << 24 + Int(bytes[start + 1]) << 16 + Int(bytes[start + 2]) << 8 + Int(bytes[start + 3]), bytes.count, "moov is last")
        let newSize = be32(bytes.count - start + extra.count)
        bytes.replaceSubrange(start..<(start + 4), with: newSize)
        // The encoder's own `udta` would come first; blank its name so the appended one is the file's only tag box.
        if let existing = bytes.indices.dropFirst(start).first(where: { $0 + 4 <= bytes.count && Array(bytes[$0..<($0 + 4)]) == Array("udta".utf8) }) {
            bytes.replaceSubrange(existing..<(existing + 4), with: Array("free".utf8))
        }
        bytes += extra

        let url = FileManager.default.temporaryDirectory.appendingPathComponent("classical-\(UUID()).m4a")
        try Data(bytes).write(to: url)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        return url
    }

    private func udta(ilstPayload: [UInt8]) -> [UInt8] {
        atom(Array("udta".utf8), atom(Array("meta".utf8), [0, 0, 0, 0] + atom(Array("ilst".utf8), ilstPayload)))
    }

    func testClassicalAtomsInMP4() throws {
        let url = try m4a(withMoovAppending: udta(ilstPayload: classicalItems()))
        let tags = try XCTUnwrap(AudioFileTags.read(fileAt: url))
        XCTAssertEqual(tags.value("work"), "Symphony No. 5")
        XCTAssertEqual(tags.value("movementname"), "Allegro con brio")
        XCTAssertEqual(tags.value("movementnumber"), "1")
        XCTAssertEqual(tags.value("movementtotal"), "4")
        XCTAssertEqual(tags.value("showmovement"), "1")
        XCTAssertEqual(tags.codec, "aac")
    }

    func testMalformedIlstAddsNothing() throws {
        let truncated = udta(ilstPayload: classicalItems())
        let hugeSize = be32(1) + Array("ilst".utf8) + [0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xF0]
        let zeroSize = be32(0) + wrk + be32(0) + Array("data".utf8)
        let overlong = atom(wrk, be32(0x7FFF_FFF0) + Array("data".utf8) + [0, 0, 0, 1, 0, 0, 0, 0])
        let cases: [[UInt8]] = [
            Array(truncated.dropLast(20)),
            atom(Array("udta".utf8), atom(Array("meta".utf8), [0, 0, 0, 0] + hugeSize)),
            udta(ilstPayload: zeroSize),
            udta(ilstPayload: overlong),
        ]
        for (index, extra) in cases.enumerated() {
            let url = try m4a(withMoovAppending: extra)
            guard let tags = AudioFileTags.read(fileAt: url) else { continue }
            for key in Self.classicalKeys {
                XCTAssertNil(tags.value(key), "case \(index) \(key)")
            }
        }
    }

    func testNonMP4IsUntouched() throws {
        let tags = try read("tagged", "flac")
        for key in Self.classicalKeys {
            XCTAssertNil(tags.value(key))
        }
    }
}
