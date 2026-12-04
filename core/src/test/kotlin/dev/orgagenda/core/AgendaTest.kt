package dev.orgagenda.core

import java.time.LocalDate
import kotlin.test.*

class AgendaTest {
    private val today = LocalDate.parse("2026-12-03")
    private val org = parseOrg("notes/work.org", javaClass.getResource("/work.org")!!.readText())
    private val entries = org.entries

    @Test
    fun groupedDates() {
        val rows = calendar(entries, today, today.plusDays(1), today).single().rows
        assertEquals(
            listOf(
                "Standup <2026-11-26 Thu 08:00 +1w>",
                "Workshop <2026-12-03 Thu 09:00>--<2026-12-05 Sat>",
                "Send review",
            ),
            rows.map { it.entry.title },
        )
        assertContains(rows.last().label, "1 天到期")
        assertContains(rows.last().label, "计划已过 1 天")
        assertEquals(6, rows.last().entry.line)
    }

    @Test
    fun configuredStates() {
        assertEquals(
            listOf("NEXT", "ACTIVE", "WATCH", "SOMEDAY"),
            listing(entries, "TODO").map { it.entry.state },
        )
        assertEquals(
            listOf("External review", "Dropped investigation"),
            listing(entries, "done").map { it.entry.title },
        )
        assertEquals("WAITING", listing(entries, "WAITING").single().entry.state)
    }

    @Test
    fun fileAndHeadlineTags() {
        val rows = listing(entries, "project")
        assertTrue(rows.any { it.entry.level == 0 && "internal" in it.entry.tags })
        assertFalse(rows.any { it.entry.title == "Private idea" })
        assertFalse(rows.any { it.entry.level > 0 && "internal" in it.entry.tags })
        assertEquals(
            "Send review",
            listing(entries, "标签／属性／状态", "+project+EFFORT>=2/NEXT").single().entry.title,
        )
    }

    @Test
    fun filtersSearchAndClock() {
        val entry = entries.first { it.state == "NEXT" }
        assertTrue(compileQuery("""category~"\v^wo(rk)$"+tag~"^URGENT$"/review/""", true)(entry))
        assertFalse(compileQuery("-work", true)(entry))
        assertEquals(entry, listing(entries, "关键词搜索", "PROPOSAL").single().entry)
        assertEquals("1:15", clockReport(entries, today, today.plusDays(1)).single().label)
    }

    @Test
    fun desktopReference() {
        val expected =
            javaClass
                .getResource("/reference.tsv")!!
                .readText()
                .lines()
                .filter(String::isNotBlank)
                .groupBy({ it.substringBefore('\t') }, { it.substringAfter('\t').toInt() })
        for ((view, lines) in expected) {
            val actual =
                if (view == "Agenda")
                    calendar(entries, today, today.plusDays(1), today).single().rows
                else listing(entries, view, today = today)
            val numbers = actual.map { it.entry.line }
            assertEquals(
                lines,
                if (view in setOf("project", "WARNING", "NEXT", "SOMEDAY")) numbers.sorted()
                else numbers,
                view,
            )
        }
    }

    @Test
    fun dateAndNumericProperties() {
        val send = entries.first { it.state == "NEXT" }
        assertTrue(compileQuery("DEADLINE<=\"<tomorrow>\"", today = today)(send))
        assertFalse(compileQuery("MISSING<2", today = today)(send))
    }

    @Test
    fun ignoreBlocksAndInactiveDates() {
        val doc =
            parseOrg(
                "a.org",
                "* Note\n[2026-12-03 Thu]\n#+begin_src text\n* TODO fake <2026-12-03 Thu>\n#+end_src",
            )
        assertEquals(1, doc.entries.size)
        assertTrue(calendar(doc.entries, today, today.plusDays(1), today).single().rows.isEmpty())
    }
}
