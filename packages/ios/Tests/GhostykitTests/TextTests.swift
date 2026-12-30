import XCTest
@testable import GhostykitText

final class TextTests: XCTestCase {
    /// Tramos de ~20 letras, siempre en límite de palabra, y nada se pierde.
    func testChunksEndAtWordsAndLoseNothing() {
        let c = Array("Te propongo la historia de Max: nadie se acuerda de su vacuna.\n\n¿La hago así?")
        var i = 0, parts: [String] = []
        while let e = PacedText.end(c, from: i, open: false) { parts.append(String(c[i..<e])); i = e }
        XCTAssertEqual(parts.joined(), String(c))
        for p in parts.dropLast() { XCTAssertGreaterThanOrEqual(p.count, 20); XCTAssertTrue(p.last!.isWhitespace || c[parts.prefix { $0 != p }.joined().count + p.count] == "\n") }
    }

    func testAHalfWordWaitsWhileItIsBeingWritten() {
        XCTAssertNil(PacedText.end(Array("Revis"), from: 0, open: true))
        XCTAssertEqual(PacedText.end(Array("Reviso tus arch"), from: 0, open: true), "Reviso tus ".count)
        XCTAssertEqual(PacedText.end(Array("Revis"), from: 0, open: false), 5)
    }

    func testBlocksKeepListsAndCodeTogether() {
        XCTAssertEqual(MarkdownText.blocks("Hola\n\n1. uno\n\n2. dos\n\nFin"), ["Hola", "1. uno\n\n2. dos", "Fin"])
        XCTAssertEqual(MarkdownText.blocks("```js\na\n\nb\n```\nya"), ["```js\na\n\nb\n```", "ya"])
        XCTAssertEqual(MarkdownText.blocks("```\na"), ["```\na\n```"], "un cerco a medias se cierra solo")
        XCTAssertEqual(MarkdownText.blocks("##"), ["##"])
    }

    func testTwoDifferentListsStayApart() { XCTAssertEqual(MarkdownText.blocks("1. uno\n\n- a\n\n- b"), ["1. uno", "- a\n\n- b"]) }

    func testATableWaitsForItsHeader() {
        XCTAssertTrue(MarkdownText.isHalfTable("| a | b")); XCTAssertTrue(MarkdownText.isHalfTable("| a | b |\n|---|")); XCTAssertFalse(MarkdownText.isHalfTable("| a | b |\n|---|:-:|")); XCTAssertFalse(MarkdownText.isHalfTable("hola | b"))
    }

    func testKinds() {
        XCTAssertEqual(["# a", "- a", "12) a", "2026 fue", "> a", "| a |", "```", "![a](b)", "hola"].map(MarkdownText.kind).map(String.init).joined(), "hlnpqtcip")
    }

    func testImagesGetTheirOwnParagraph() {
        XCTAssertEqual(MarkdownText.blocks(MarkdownText.imagesApart("Mira ![x](https://a.b/c.png) esto")), ["Mira", "![x](https://a.b/c.png)", " esto"])
    }

    func testTableRowsAreCleanText() {
        XCTAssertEqual(Tabular.rows("| **a** | b\\|c |\n|---|:-:|\n| [uno](https://x.y) | `2` |"), [["a", "b|c"], ["uno", "2"]])
        XCTAssertEqual(Tabular.tsv([["a", "b\tc"]]), "a\tb c")
    }

    /// De fábrica no se baja nada: la dirección la escribió un modelo.
    func testImagesAreOffUntilTheAppSaysSo() { XCTAssertFalse(GhostykitTheme().images(URL(string: "https://a.b/c.png")!)) }
}
