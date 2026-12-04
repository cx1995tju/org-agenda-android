package dev.orgagenda.core

import kotlin.test.*

class ReaderMediaTest {
    @Test
    fun browserAndImageLinks() {
        val runs =
            inlineMarkup(
                "点https://example.org/a_(b)。 ~http://code.net~ [[http://site.org/p?q=1][网站]]"
            )
        assertEquals(
            listOf("https://example.org/a_(b)", "http://site.org/p?q=1"),
            runs.mapNotNull { it.target },
        )
        val path = "docs/book.org"
        assertEquals("images/a b.PNG", imageAddress(path, "FILE:../images/a%20b.PNG"))
        assertEquals("docs/a+b.svg", imageAddress(path, "./a+b.svg"))
        assertEquals("https://site.org/a.jpg?v=1", imageAddress(path, "https://site.org/a.jpg?v=1"))
        for (link in
            listOf(
                "../../out.jpg",
                "javascript:foo.jpg",
                "file://host/foo.png",
                "https://example.org/doc?id=x.png",
                "file:other.org::x.png",
            )) assertNull(imageAddress(path, link), link)
    }

    @Test
    fun targetsPreferDefinitionsAndIgnoreLiteralText() {
        val source =
            parseOrg(
                "docs/a.org",
                "[[定义]]\n~<<定义>>~\n#+begin_src org\n<<定义>>\n#+end_src\n文本 <<定义>>\n<<定义>>",
            )
        val other = parseOrg("b.org", "* 定义\n<<定义>>")
        val docs = listOf(source, other)
        for (link in listOf("定义", "<<定义>>")) assertEquals(
            Location(source.path, 6),
            resolveOrgLink(docs, source, link),
        )
        assertEquals(Location(other.path, 2), resolveOrgLink(docs, source, "file:../b.org::定义"))
        assertEquals(Location(other.path, 2), resolveOrgLink(docs, source, "file:../b.org::<<定义>>"))
        assertNull(inlineMarkup("<<<radio>>>").single().anchor)
    }

    @Test
    fun tablesKeepCellBoundariesAndSourcePositions() {
        val lines =
            listOf(
                "| A | B |",
                "|---+---|",
                "| one\\|two | three",
                "end",
                "#+begin_src org",
                "| code |",
                "#+end_src",
                "#+BEGIN: clocktable",
                "| clock |",
                "#+END:",
            )
        val tables = readerTables(lines, readerBlocks(lines))
        assertEquals(listOf(1, 9), tables.map { it.first })
        assertEquals(listOf("A", "B"), tables.first().rows[0].cells)
        assertTrue(tables.first().rows[1].separator)
        assertEquals(listOf("one|two", "three"), tables.first().rows[2].cells)
    }
}
