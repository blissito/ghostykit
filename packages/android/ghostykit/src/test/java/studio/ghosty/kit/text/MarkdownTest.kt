package studio.ghosty.kit.text

import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.BulletList
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    private fun children(node: Node): List<Node> = generateSequence(node.firstChild) { it.next }.toList()

    @Test fun parsesBlocksInOrder() {
        val doc = parseChunk("# Título\n\nUn párrafo.\n\n- uno\n- dos\n\n```kotlin\nval x = 1\n```\n").document
        assertEquals(listOf(Heading::class, Paragraph::class, BulletList::class, FencedCodeBlock::class), children(doc).map { it::class })
    }

    @Test fun parsesGfmTables() = assertTrue(parseChunk("| a | b |\n|---|---|\n| 1 | 2 |\n").document.firstChild is TableBlock)

    @Test fun extractsTasksAndStripsTheirMarker() {
        val parsed = parseChunk("- [x] hecho\n- [ ] pendiente\n- normal\n")
        val items = children(parsed.document.firstChild).filterIsInstance<ListItem>()
        assertEquals(3, items.size)
        assertEquals(true, parsed.tasks[items[0]])
        assertEquals(false, parsed.tasks[items[1]])
        assertTrue(items[2] !in parsed.tasks)
        assertEquals("hecho", ((items[0].firstChild as Paragraph).firstChild as Text).literal)
    }

    @Test fun splitsWithoutBreakingCodeOrLists() {
        assertEquals(listOf("Hola", "- a\n\n- b", "```\nx\n\ny\n```", "Fin"), splitMarkdownBlocks("Hola\n\n- a\n\n- b\n\n```\nx\n\ny\n```\nFin"))
        assertTrue(splitMarkdownBlocks("\n\n").isEmpty())
    }

    @Test fun prewarmLeavesBlocksAndChunksReady() {
        val long = buildString { repeat(60) { i -> append("## Sección $i\n\nUn párrafo con **negritas** y `código`.\n\n- uno\n- [x] hecho\n\n| a | b |\n|---|---|\n| $i | ${i * 2} |\n\n") } }
        prewarmMarkdown(listOf(long))
        val blocks = MarkdownCache.blocks(long)
        assertSame(blocks, MarkdownCache.blocks(long))
        assertSame(MarkdownCache.chunk(blocks.first()), MarkdownCache.chunk(blocks.first()))
    }

    @Test fun tablesCopyAsTsv() = assertEquals("a\tb\n1 2\t3", tsv(listOf(listOf("a", "b"), listOf("1\n2", "3"))))

    @Test fun chunksEndOnWholeWords() {
        val text = "Reviso tus archivos y te digo qué encontré hoy"
        val end = PacedReveal.chunkEnd(text, 0, onlyWholeWords = true)!!
        assertTrue(end >= PacedReveal.CHARS_PER_CHUNK && text[end - 1] == ' ')
        assertNull("una palabra a medias espera", PacedReveal.chunkEnd("Rev", 0, onlyWholeWords = true))
        assertEquals(3, PacedReveal.chunkEnd("Rev", 0, onlyWholeWords = false))
        // Un salto de línea cierra el tramo: abre bloque
        assertEquals('\n', "Una línea ya terminada\nOtra".let { it[PacedReveal.chunkEnd(it, 0, true)!!] })
    }

    @Test fun onlyWhatArrivesLiveIsRevealed() {
        val memory = RevealMemory()
        assertNull("lo guardado sale entero", memory.of("a", live = false))
        val live = memory.of("b", live = true)!!
        assertEquals(0, live.released)
        assertSame("al volver la fila, sigue donde iba", live, memory.of("b", live = false))
    }

    @Test fun twoDifferentListsStayApart() {
        assertEquals(listOf("1. uno", "- a\n\n- b"), splitMarkdownBlocks("1. uno\n\n- a\n\n- b"))
        assertEquals("lo sangrado es del mismo punto", 1, splitMarkdownBlocks("1. uno\n\n   - a\n\n2. dos").size)
    }

    @Test fun aTableWaitsForItsHeader() {
        assertTrue(isHalfTable("| a | b")); assertTrue(isHalfTable("| a | b |\n|---|"))
        assertFalse(isHalfTable("| a | b |\n|---|:-:|")); assertFalse(isHalfTable("hola | b"))
    }

    @Test fun imagesAreOffUntilTheAppTrustsThem() {
        assertFalse(GhostykitStyle().images("https://example.com/a.png"))
        assertTrue(GhostykitStyle(images = { it.startsWith("https://example.com/") }).images("https://example.com/a.png"))
    }
}
