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
}
