package dev.orgagenda.core

import kotlin.test.*

class AgendaOutlineTest {
    private fun org(path: String, vararg lines: String) =
        parseOrg(path, lines.joinToString("\n")).entries

    private fun List<OutlineRow>.lines() = map { "  ".repeat(it.depth) + it.title }

    @Test
    fun statesAndSearchKeepVisibleAncestors() {
        val entries =
            org(
                "a.org",
                "#+CATEGORY: Tasks",
                "* WATCH Project :warning:",
                "needle",
                "** TODO Bridge",
                "*** NEXT Plan",
                "**** ACTIVE Ship",
                "needle",
                "** SOMEDAY Later",
                "* Plain section",
                "** ACTIVE Independent :WARNING:",
                "* NEXT Other",
            ) + org("c.org", "#+category: tasks", "** NEXT Review", "*** ACTIVE Deliver", "needle")
        assertEquals(
            listOf(
                "Tasks:",
                "  a.org",
                "    NEXT Plan",
                "    NEXT Other",
                "  c.org",
                "    NEXT Review",
            ),
            agendaOutline(entries, "NEXT").lines(),
        )
        assertEquals(
            listOf(
                "Tasks:",
                "  a.org",
                "    NEXT Plan",
                "      ACTIVE Ship",
                "    ACTIVE Independent",
                "    NEXT Other",
                "  c.org",
                "    NEXT Review",
                "      ACTIVE Deliver",
            ),
            agendaOutline(entries, nextActive).lines(),
        )
        assertEquals(
            listOf(
                "Tasks:",
                "  a.org",
                "    WATCH Project",
                "      NEXT Plan",
                "        ACTIVE Ship",
                "      SOMEDAY Later",
                "    ACTIVE Independent",
                "    NEXT Other",
                "  c.org",
                "    NEXT Review",
                "      ACTIVE Deliver",
            ),
            agendaOutline(entries, fourStates).lines(),
        )
        val filter = compileQuery("""/Project\|Ship\|Independent/""", resultFilter = true)
        assertEquals(
            listOf("Tasks:", "  WATCH Project", "    ACTIVE Ship", "  ACTIVE Independent"),
            agendaOutline(entries, fourStates, keep = filter).lines(),
        )
        val search = agendaOutline(entries, "关键词搜索", "needle")
        assertEquals(
            listOf(
                "Tasks:",
                "  a.org",
                "    WATCH Project",
                "      ACTIVE Ship",
                "  c.org",
                "    ACTIVE Deliver",
            ),
            search.lines(),
        )
        assertEquals(Location("c.org", 3), search.last().target)
    }

    @Test
    fun inheritsCategoriesAndCanRejoinAnAncestor() {
        val entries =
            org(
                "projects.org",
                "#+CATEGORY: Projects",
                "#+category: ignored",
                "* NEXT Alpha",
                "** NEXT Review",
                ":PROPERTIES:",
                ":CATEGORY: weekly",
                ":END:",
                "*** ACTIVE Prepare",
                "**** NEXT Report",
                ":PROPERTIES:",
                ":CATEGORY: PROJECTS",
                ":END:",
                "#+category: ignored",
            ) +
                org("weekly_record/b.org", "* NEXT Beta", "** ACTIVE Review") +
                org("weekly_record/c.org", "* ACTIVE Gamma")
        assertEquals(
            listOf(
                "Projects:",
                "  NEXT Alpha",
                "    NEXT Report",
                "weekly:",
                "  projects.org",
                "    NEXT Review",
                "      ACTIVE Prepare",
                "  weekly_record/",
                "    b.org",
                "      NEXT Beta",
                "        ACTIVE Review",
                "    c.org",
                "      ACTIVE Gamma",
            ),
            agendaOutline(entries, fourStates).lines(),
        )
        assertEquals("dev/design", org("work/dev/design.org", "* Header").single().category)
        assertEquals("work/dev", org("work/dev/index.org", "* Header").single().category)
    }

    @Test
    fun onlyMatchedIndexesBecomeNavigationTargets() {
        fun fixture(path: String, vararg lines: String) =
            org("dir tree/$path", "#+CATEGORY: Work", *lines)
        val entries =
            fixture("a.org", "* NEXT Build") +
                fixture(
                    "dev/index.org",
                    "#+TITLE: index.org",
                    "#+FILETAGS: :warning:",
                    "* NEXT Development",
                ) +
                fixture("dev/ticket.org", "* NEXT Fix", "** NEXT Verify") +
                fixture("devops/index.org", "* DONE Hidden") +
                fixture("devops/ticket.org", "* NEXT Deploy") +
                fixture(
                    "index.org",
                    "#+FILETAGS: :warning:",
                    "* NEXT Overview",
                    "** NEXT Milestone",
                    "* NEXT Decisions",
                )
        val rows = agendaOutline(entries, "NEXT")
        assertEquals(
            listOf(
                "Work:",
                "  NEXT Overview",
                "    NEXT Milestone",
                "  NEXT Decisions",
                "  a.org",
                "    NEXT Build",
                "  dev/",
                "    NEXT Development",
                "    ticket.org",
                "      NEXT Fix",
                "        NEXT Verify",
                "  devops/",
                "    ticket.org",
                "      NEXT Deploy",
            ),
            rows.lines(),
        )
        assertEquals(Location("dir tree/index.org", 1), rows.first().target)
        assertEquals(
            Location("dir tree/dev/index.org", 1),
            rows.single { it.title == "dev/" }.target,
        )
        assertNull(rows.single { it.title == "devops/" }.target)
        assertEquals(Location("dir tree/dev/ticket.org", 1), rows[8].target)
        assertEquals(Location("dir tree/dev/ticket.org", 3), rows[10].target)
        val warnings = agendaOutline(entries, "WARNING")
        assertEquals(
            listOf(
                "Work:",
                "  NEXT Overview",
                "    NEXT Milestone",
                "  NEXT Decisions",
                "  [FILE] dev/",
                "    NEXT Development",
            ),
            warnings.lines(),
        )
        assertEquals(Location("dir tree/index.org", 1), warnings.first().target)
        assertEquals(
            listOf("Work:", "  NEXT Development"),
            agendaOutline(entries, "NEXT", keep = { it.title == "Development" }).lines(),
        )
        assertEquals(
            Location("dir tree/dev/index.org", 1),
            agendaOutline(entries, "NEXT", keep = { it.title == "Development" }).first().target,
        )
    }

    @Test
    fun warningMatchesBothSpellingsAndHonorsFileTitlesAndTagFilters() {
        val entries =
            org(
                "a.org",
                "#+CATEGORY: Work",
                "* DONE Old :WARNING:",
                "* NEXT Hidden :warning:",
                ":PROPERTIES:",
                ":DISABLE_TAG_FILTER: warning",
                ":END:",
            ) +
                org(
                    "c.org",
                    "#+category: work",
                    "#+title: Field notes",
                    "#+FILETAGS: :warning:",
                    "* NEXT Review",
                )
        assertEquals(
            listOf(
                "Work:",
                "  a.org",
                "    DONE Old",
                "  [FILE] c.org — Field notes",
                "    NEXT Review",
            ),
            agendaOutline(entries, "WARNING").lines(),
        )
        assertEquals(
            listOf("work:", "  [FILE] Field notes", "    NEXT Review"),
            agendaOutline(entries, "标签／属性／状态", "warning").lines(),
        )
    }
}
