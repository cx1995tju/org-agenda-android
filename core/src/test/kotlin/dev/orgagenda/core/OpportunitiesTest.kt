package dev.orgagenda.core

import java.time.LocalDate
import kotlin.test.*

class OpportunitiesTest {
    private fun org(name: String, vararg lines: String) =
        parseOrg("$name.org", lines.joinToString("\n")).entries

    @Test
    fun opportunitiesMatchWholeTagsOnceAndRespectOverrides() {
        val entries =
            org(
                "ideas",
                "#+CATEGORY: thought",
                "* Sketch :thought:",
                "** NEXT Explore :Chance:",
                "* DONE Review :TREND:",
                "* Combined :chance:trend:",
                "* Other :afterthought:",
                "* Archived :thought:ARCHIVE:",
                "* Disabled :chance:",
                ":PROPERTIES:",
                ":DISABLE_TAG_FILTER: :chance:",
                ":END:",
                "* Prototype :idea:",
                "* Custom :lead:",
            )
        assertEquals(
            listOf("thought:", "Sketch", "NEXT Explore", "DONE Review", "Combined", "Prototype"),
            agendaOutline(entries, opportunities).map { it.title },
        )
        assertEquals(
            "Custom",
            listing(entries, opportunities, opportunityTags = setOf("LEAD")).single().entry.title,
        )
        assertTrue(listing(entries, opportunities, opportunityTags = emptySet()).isEmpty())
    }

    @Test
    fun fileMatchesAreNavigableWithoutInheritanceOrHeadlines() {
        val entries =
            org("empty", "#+filetags: :thought:trend:") +
                org(
                    "notes",
                    "#+TITLE: Field notes",
                    "#+FILETAGS: :IDEA:Research:",
                    "#+noinherit:",
                    "* NEXT Explore :chance:urgent:",
                    "* NEXT Read",
                ) +
                org(
                    "other",
                    "#+FILETAGS: :idea:Private:",
                    "#+DISABLE_FILETAGS_FILTER: :IDEA:",
                    "* NEXT Other",
                ) +
                org("hidden", "#+FILETAGS: :trend:", "#+DISABLE_FILETAGS_FILTER:", "* NEXT Hidden")
        val rows = agendaOutline(entries, opportunities)
        assertEquals(
            listOf("empty:", "[FILE] empty", "notes:", "[FILE] Field notes", "NEXT Explore"),
            rows.map { it.title },
        )
        assertEquals(Location("notes.org", 1), rows[3].target)
        assertEquals(2, rows.last().depth)
        fun filter(value: String) =
            agendaOutline(entries, "NEXT", keep = compileQuery(value, true)).mapNotNull {
                it.entry?.title
            }
        assertEquals(listOf("Explore", "Read"), filter("idea"))
        assertEquals(listOf("Other"), filter("private-idea"))
        assertEquals(listOf("Explore"), filter("""tag~"^resear"+urgent"""))
        val names = entries.filter { it.state == "NEXT" }.flatMap { it.filterTags }.toSet()
        assertEquals(listOf("Research"), filterCompletions("res", names))
        assertEquals(listOf("urgent+Research"), filterCompletions("urgent+res", names))
        assertEquals(emptyList(), filterCompletions("tre", names))
        assertFalse("Research" in entries.first { it.title == "Explore" }.tags)
    }

    @Test
    fun disabledFileTagsKeepExplicitTagsAndOtherEligibleTags() {
        val entries =
            org(
                "work",
                "#+FILETAGS: :idea:Team:",
                "#+disable_filetags_filter: :IDEA:",
                "* NEXT Inherited",
                "* NEXT Explicit :idea:",
                "#+FILETAGS: :wrong:",
            )
        assertEquals("Explicit", listing(entries, opportunities).single().entry.title)
        assertEquals("Explicit", entries.single(compileQuery("team+idea", true)).title)
        assertEquals(3, entries.count(compileQuery("team", true)))
        val mixed =
            org(
                "mixed",
                "#+FILETAGS: :idea:chance:",
                "#+DISABLE_FILETAGS_FILTER: idea",
                "* Local :chance:trend:",
                ":PROPERTIES:",
                ":DISABLE_TAG_FILTER: chance",
                ":END:",
            )
        assertEquals(listOf("mixed", "Local"), listing(mixed, opportunities).map { it.entry.title })
    }

    @Test
    fun calendarFilterIncludesUninheritedTags() {
        val entries =
            org(
                "project",
                "#+FILETAGS: :idea:",
                "#+noinherit:",
                "* Plan :review:",
                "SCHEDULED: <2026-12-15 Tue>",
            ) + org("other", "* Other :review:", "SCHEDULED: <2026-12-15 Tue>")
        val date = LocalDate.parse("2026-12-15")
        assertEquals("project", listing(entries, opportunities).single().entry.title)
        assertEquals(
            "Plan",
            calendar(
                    entries,
                    date,
                    date.plusDays(1),
                    date,
                    keep = compileQuery("idea+review", true),
                )
                .single()
                .rows
                .single()
                .entry
                .title,
        )
    }

    @Test
    fun fileRowsUseDefaultPriorityBetweenAAndC() {
        val entries =
            org("sorted", "#+CATEGORY: Notes", "#+FILETAGS: :idea:warning:") +
                org(
                    "priorities",
                    "#+CATEGORY: Tasks",
                    "* [#C] Later :idea:warning:",
                    ":PROPERTIES:",
                    ":CATEGORY: Backlog",
                    ":END:",
                    "* [#A] First :idea:warning:",
                )
        for (view in listOf(opportunities, "WARNING")) {
            assertEquals(
                listOf("Tasks:", "[#A] First", "Notes:", "[FILE] sorted", "Backlog:", "[#C] Later"),
                agendaOutline(entries, view).map { it.title },
            )
        }
    }
}
