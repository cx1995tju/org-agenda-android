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
    fun htmlLinksResolveFromTheContainingDocument() {
        val source = "notes/design.org"
        val bullet = "- [[./wqe-layout.exc.html][wqe layout]]"
        val lines = listOf(bullet)
        val body = readerLists(lines, readerBlocks(lines)).bullets.getValue(1).body
        val link = inlineMarkup(body).single()
        assertEquals("wqe layout", link.text)
        assertEquals(
            RepositoryHtmlLink("notes/wqe-layout.exc.html"),
            repositoryHtmlLink(source, requireNotNull(link.target)),
        )
        assertEquals(
            RepositoryHtmlLink("图/a+b c.HTM", "v=1", "layout"),
            repositoryHtmlLink(source, "file:../图/a+b%20c.HTM?v=1#layout"),
        )
        for (target in
            listOf(
                "../../out.html",
                "file://example.org/out.html",
                "https://example.org/a.html",
                "id:layout.html",
                "doc.org",
                "file:doc.org::layout.html",
            )) {
            assertNull(repositoryHtmlLink(source, target), target)
        }
    }

    @Test
    fun attachmentPathsHandleEncodedNamesAndStayWithinRepository() {
        val source = "notes/projects/index.org"
        val link = inlineMarkup("[[file:../资料/A+B%20C.PDF][说明]]").single()
        assertEquals("notes/资料/A+B C.PDF", attachmentPath(source, requireNotNull(link.target)))
        assertEquals("notes/projects/media/clip.mp4", attachmentPath(source, "./media/clip.mp4"))
        assertEquals("a.xlsx", attachmentPath(source, "/a.xlsx"))
        for (target in
            listOf(
                "../../../secret.pdf",
                "content://docs/x.pdf",
                "file://server/a.zip",
                "id:important.pdf",
                "file:a.org::plan",
                "#note",
            )) {
            assertNull(attachmentPath(source, target), target)
        }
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
