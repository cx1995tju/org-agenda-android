package dev.orgagenda.core

import kotlin.test.*

class HtmlReaderTest {
    @Test
    fun delimitersRespectCodeAndCurrency() {
        val input =
            "Inline \\(\\frac{x_1}{2}\\) and \$x\$, price \$5 and \$10. ~\\(code\\)~ =\$raw\$="
        val math = inlineMarkup(input, math = true).mapNotNull { it.formula }
        assertEquals(listOf("\\frac{x_1}{2}", "x"), math.map { it.tex })
        assertTrue(math.none { it.display })
    }

    @Test
    fun displayMathAndUntrustedTextAreKeptSeparate() {
        val doc =
            parseOrg(
                "notes/test.org",
                listOf(
                        "* Math",
                        "\\[",
                        "\\frac{a}{b}",
                        "\\]",
                        "\\begin{align*}",
                        "x &= 2",
                        "\\end{align*}",
                        "#+begin_src html",
                        "<script>bad()</script> \\(code\\)",
                        "#+end_src",
                        "[[file:a+b.org::目标][go]]",
                        "[[file:../图.png]]",
                    )
                    .joinToString("\n"),
            )
        val html = readerHtml(doc)
        assertEquals(2, Regex("class=\"math display\"").findAll(html).count())
        assertTrue("data-line=\"2\"" in html)
        assertTrue("\\begin{align*}\nx &amp;= 2\n\\end{align*}" in html)
        assertTrue("&lt;script&gt;bad()&lt;/script&gt; \\(code\\)" in html)
        assertTrue("/follow?target=file%3Aa%2Bb.org%3A%3A" in html)
        assertTrue("/image?path=%E5%9B%BE.png" in html)
    }

    @Test
    fun mermaidBlocksPreserveLiteralSourceAndLoadRendererOnce() {
        val html =
            readerHtml(
                parseOrg(
                    "diagrams.org",
                    """
            #+BEGIN_SRC MERMAID :file output.svg
            flowchart LR
              A["</code> & label"] --> B
            #+END_SRC
            #+begin_mermaid
            sequenceDiagram
            #+end_mermaid
        """
                        .trimIndent(),
                )
            )
        assertEquals(2, Regex("class=\"org-diagram\"").findAll(html).count())
        assertEquals(1, Regex("/mermaid/mermaid.min.js").findAll(html).count())
        assertTrue(
            """<span data-line="3">  A[&quot;&lt;/code&gt; &amp; label&quot;] --&gt; B</span>""" in
                html
        )
    }

    @Test
    fun examplesAndUnclosedBlocksStayAsSource() {
        val html =
            readerHtml(
                parseOrg(
                    "examples.org",
                    """
            #+begin_example
            #+begin_src mermaid
            flowchart LR
            #+end_src
            #+end_example
            #+begin_src mermaid-other
            flowchart TD
            #+end_src
            #+begin_src mermaid
            unfinished
        """
                        .trimIndent(),
                )
            )
        assertFalse("/mermaid/mermaid.min.js" in html)
        assertFalse("org-diagram" in html)
        assertTrue("unfinished" in html)
    }

    @Test
    fun browserPageUsesRelativeAssetsAndEscapesLinkAddresses() {
        val doc = parseOrg("A&B.org", "[[file:sub/a+b.png]]\n[[https://host.test/page][website]]")
        val html = readerHtml(doc, "./") { "https://host.test/link?a=1&b=\"label\"" }
        assertTrue("<title>A&amp;B.org</title>" in html)
        assertTrue("""src="./reader.js"""" in html)
        assertTrue("""src="./image?path=sub%2Fa%2Bb.png"""" in html)
        assertTrue("""href="https://host.test/link?a=1&amp;b=&quot;label&quot;"""" in html)
        assertFalse("/follow?target=" in html)
    }
}
