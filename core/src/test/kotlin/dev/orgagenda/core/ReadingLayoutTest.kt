package dev.orgagenda.core

import kotlin.test.*

class ReadingLayoutTest {
    @Test
    fun emphasisAndLinksKeepTheirMeaning() {
        val runs = inlineMarkup("中文+旧方案+与 ++obsolete++ *very /bold/* [[file:a.org][+past+]]")
        assertEquals("中文旧方案与 obsolete very bold past", runs.joinToString("") { it.text })
        assertEquals(
            listOf("旧方案", "obsolete", "past"),
            runs.filter { '+' in it.marks }.map { it.text },
        )
        assertEquals(setOf('*', '/'), runs.single { it.text == "bold" }.marks)
        assertEquals("file:a.org", runs.last().target)
        assertEquals(setOf('_'), inlineMarkup("_under_").single().marks)
    }

    @Test
    fun preserveLiteralAndUnmatchedText() {
        val text = "C++17 and 1+2 plus + unfinished"
        assertEquals(listOf(InlineRun(text)), inlineMarkup(text))
        val runs = inlineMarkup("~[[id:x]] +raw+~ =*raw*= [[file:a+b.org]]")
        assertEquals(InlineRun("[[id:x]] +raw+", setOf('~')), runs.first())
        assertEquals(InlineRun("*raw*", setOf('=')), runs[2])
        assertEquals("file:a+b.org", runs.last().target)
    }

    @Test
    fun nestedListsKeepSourceLinesAndIndependentFolds() {
        val lines =
            listOf(
                "* Heading",
                "- [X] Parent",
                "  continuation",
                "  1) ordered",
                "  2) [ ] next",
                "- Term :: meaning",
                "After",
                "#+begin_src org",
                "- fake",
                "#+end_src",
                "1. final",
            )
        val blocks = readerBlocks(lines)
        val lists = readerLists(lines, blocks)
        assertEquals(ListGroup(2, 6, 2, 0), lists.groups[2])
        assertEquals(ListGroup(4, 5, 2, 1), lists.groups[4])
        assertEquals("☑", lists.bullets[2]?.prefix)
        assertEquals("2) ☐", lists.bullets[5]?.prefix)
        assertEquals("Term", lists.bullets[6]?.term)
        assertEquals("meaning", lists.bullets[6]?.body)
        assertEquals(2, lists.continuationColumns[3])
        assertNull(lists.bullets[9])
        assertEquals(
            listOf(1, 2, 7, 8, 11),
            visibleReaderLines(blocks, lists, emptySet(), setOf(2, 4)),
        )
        assertEquals(
            listOf(1, 2, 3, 4, 6, 7, 8, 9, 11),
            visibleReaderLines(blocks, lists, setOf(8), setOf(4)),
        )
    }

    @Test
    fun blockKindsAndBrokenDelimiters() {
        val lines =
            listOf(
                "#+BEGIN_SRC kotlin :results output",
                "+literal+",
                "#+END_SRC",
                "#+begin_quote",
                "*emphasis*",
                "#+end_quote",
                "#+BEGIN: clocktable",
                "| 1 |",
                "#+END:",
                "#+begin_example",
                "Unclosed",
                "Last line",
            )
        val blocks = readerBlocks(lines)
        assertEquals(
            listOf("SRC · kotlin", "QUOTE", "CLOCKTABLE", null),
            blocks.map { it.blockName },
        )
        assertTrue(blocks[0].literal)
        assertFalse(blocks[1].literal)
        assertEquals(
            listOf(1, 4, 7, 10, 11, 12),
            visibleReaderLines(blocks, readerLists(lines, blocks), emptySet(), emptySet()),
        )
    }

    @Test
    fun plainStarsAndTwoBlankLinesEndAList() {
        val lines = listOf("- one", "", "", "- two", "  * three", "* actual heading")
        val lists = readerLists(lines, readerBlocks(lines))
        assertEquals(listOf(1, 4, 5), lists.groups.keys.sorted())
        assertNull(lists.bullets[6])
    }

    @Test
    fun deepListColumnsPreserveOriginalNestingAndBlockMargins() {
        val lines =
            listOf(
                "*** Heading",
                "- first",
                "\t10. second",
                "\t\t+ third",
                "\t\t\t- fourth",
                "\t\t\t  continued",
                "\t\t\t  #+begin_example",
                "\t\t\t  code",
                "\t\t\t    nested",
                "\t\t\t  #+end_example",
                "\t\t+ sibling",
                "\t11. sibling",
                "- last",
            )
        val blocks = readerBlocks(lines)
        val lists = readerLists(lines, blocks)
        assertEquals(listOf(0, 2, 6, 8, 6, 2, 0), lists.bullets.values.map { it.column })
        assertEquals(listOf(10, 10, 10, 10, 10), (6..10).map { lists.continuationColumns[it] })
        assertEquals("code", lists.blockText[8])
        assertEquals("  nested", lists.blockText[9])
        assertEquals(listOf(1, 2, 3, 13), visibleReaderLines(blocks, lists, emptySet(), setOf(3)))
        val doc = parseOrg("list.org", lines.joinToString("\n"))
        val html = readerHtml(doc)
        assertContains(html, """data-line="6" style="margin-inline-start:min(6.5rem,42%)" """)
        assertContains(html, """<pre data-line="9">  nested</pre>""")
        assertEquals(html, readerHtml(doc))
    }

    @Test
    fun spacingAfterBulletUsesNextTabStop() {
        val lines =
            listOf(
                "  - first",
                "    -\tsecond",
                "          - third",
                "             - fourth",
                "                 continued",
                "          - sibling",
            )
        val lists = readerLists(lines, readerBlocks(lines))
        assertEquals(listOf(0, 2, 8, 10, 8), lists.bullets.values.map { it.column })
        assertEquals(12, lists.continuationColumns[5])
    }
}
