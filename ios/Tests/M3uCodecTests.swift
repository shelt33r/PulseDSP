import XCTest

final class M3uCodecTests: XCTestCase {
    func testParsesBomRelativeUnicodeAndEmptyLines() {
        let content = "\u{FEFF}#EXTM3U\r\n\r\n#EXTINF:215,Артист - Песня\r\nМузыка/Альбом/Песня.flac\r\n\r\n#EXTINF:-1,Track 2\n../Other/Track 2.mp3\n\nNoExtInf.wav\n"
        let parsed = M3uCodec.parse(content)
        XCTAssertEqual(parsed.count, 3)
        XCTAssertEqual(parsed[0].path, "Музыка/Альбом/Песня.flac")
        XCTAssertEqual(parsed[0].title, "Артист - Песня")
        XCTAssertEqual(parsed[0].durationSec, 215)
        XCTAssertEqual(parsed[1].path, "../Other/Track 2.mp3")
        XCTAssertEqual(parsed[2].path, "NoExtInf.wav")
        XCTAssertNil(parsed[2].title)
    }

    func testWritesValidM3u8() {
        let output = M3uCodec.write([
            M3uEntry(path: "Rock/Track.mp3", title: "Artist - Track", durationSec: 180),
            M3uEntry(path: "Raw.flac")
        ])
        XCTAssertEqual(output, "#EXTM3U\n#EXTINF:180,Artist - Track\nRock/Track.mp3\nRaw.flac\n")
    }

    func testMatchesByRelativePathThenFileNameCaseInsensitive() {
        struct Fake { let id: String; let rel: String; let name: String }
        let lib = [
            Fake(id: "1", rel: "AlbumA/song.flac", name: "song.flac"),
            Fake(id: "2", rel: "AlbumB/song.flac", name: "song.flac")
        ]
        let entries = [
            M3uEntry(path: "C:\\Music\\AlbumB\\SONG.FLAC"),
            M3uEntry(path: "missing.mp3")
        ]
        let res = M3uCodec.matchEntries(entries, in: lib, relativePathOf: { $0.rel }, fileNameOf: { $0.name })
        XCTAssertEqual(res.matched.map(\.id), ["2"])
        XCTAssertEqual(res.unmatched.count, 1)
    }
}
