package dev.orgagenda.core

import java.time.*
import kotlin.test.*

class ReaderTest {
    @Test
    fun foldMetadataPreservingLinesAndLiteralBlocks() {
        val lines =
            listOf(
                "#+TITLE: Demo",
                "#+FILETAGS: :staff:",
                "* TODO Review",
                "DEADLINE: <2026-12-04 Fri>",
                ":PROPERTIES:",
                ":ID: test",
                ":END:",
                "Body",
                "#+begin_src org",
                ":LOGBOOK:",
                ":END:",
                "#+end_src",
                ":MALFORMED:",
                "Still visible",
            )
        val blocks = readerBlocks(lines)
        assertEquals(
            listOf(1..2, 4..4, 5..7),
            blocks.filter { it.metadata != null }.map { it.first..it.last },
        )
        assertEquals(9..12, blocks.single { it.literal }.let { it.first..it.last })
        assertEquals((1..lines.size).toList(), blocks.flatMap { (it.first..it.last).toList() })
        assertNull(blocks.last().metadata)
    }

    @Test
    fun resolveFilesHeadingsAndIdsWithinSnapshot() {
        val source = parseOrg("a/start.org", "* Start")
        val dest =
            parseOrg(
                "b/with space.org",
                ":PROPERTIES:\n:ID: file-id\n:END:\n* NEXT Target\n:PROPERTIES:\n:ID: global\n:CUSTOM_ID: local\n:END:\ntext",
            )
        val docs = listOf(source, dest)
        val heading = Location(dest.path, 4)
        for (link in
            listOf(
                "file:../b/with%20space.org::*Target",
                "file:../b/with space.org::#local",
                "id:global",
                "../b/with space.org::4",
            )) assertEquals(heading, resolveOrgLink(docs, source, link), link)
        assertEquals(Location(dest.path, 1), resolveOrgLink(docs, source, "id:file-id"))
        assertEquals(heading, resolveOrgLink(docs, dest, "#local"))
        assertNull(resolveOrgLink(docs, source, "file:../../etc/test.org"))
        assertNull(resolveOrgLink(docs, source, "file:../b/with space.org::#missing"))
    }

    @Test
    fun idLinkResolvesTheSuffixInTheIdentifiedDocument() {
        val id = "CE38BE0A-9B1B-4B7B-A5D4-6BD7A7B6B4E9"
        val link = "[[id:$id::DS][DS]]"
        val source = parseOrg("start.org", "* Start\n<<DS>> <<only-here>>\n$link")
        val destination =
            parseOrg(
                "nested/notes.org",
                """
            :PROPERTIES:
            :ID: $id
            :END:
            * DS
            Earlier mention of DS.
            * NEXT Data Structures
            :PROPERTIES:
            :ID: heading-id
            :CUSTOM_ID: course
            :END:
            Text <<DS>>.
        """
                    .trimIndent(),
            )
        val docs = listOf(source, destination)
        fun at(target: String) = resolveOrgLink(docs, source, target)
        val run = inlineMarkup(link).single()
        assertEquals("DS", run.text)
        assertEquals(Location(destination.path, 11), at(requireNotNull(run.target)))
        assertEquals(Location(destination.path, 11), at("id:heading-id::DS"))
        assertEquals(Location(destination.path, 6), at("id:$id::Data%20Structures"))
        assertEquals(Location(destination.path, 4), at("id:$id::*DS"))
        assertEquals(Location(destination.path, 6), at("id:$id::#course"))
        assertEquals(Location(destination.path, 1), at("id:$id"))
        assertEquals(Location(destination.path, 6), at("id:heading-id"))
        assertNull(at("id:missing::DS"))
        assertNull(at("id:$id::only-here"))
        assertNull(at("id:$id::Earlier mention"))
    }

    @Test
    fun calendarPlanningAndTimeRanges() {
        val zone = ZoneId.of("Asia/Shanghai")
        val e =
            parseOrg(
                    "a.org",
                    "* Meeting\nSCHEDULED: <2026-12-04 Fri 9:30>--<2026-12-05 Sat 11:00> DEADLINE: <2026-12-08 Tue>",
                )
                .entries
                .single()
        val planned = e.dates.first().calendarEvent(zone)
        assertEquals(Instant.parse("2026-12-04T01:30:00Z").toEpochMilli(), planned.begin)
        assertEquals(Instant.parse("2026-12-05T03:00:00Z").toEpochMilli(), planned.end)
        assertFalse(planned.allDay)
        val due = e.dates.last().calendarEvent(zone)
        assertTrue(due.allDay)
        assertEquals(Instant.parse("2026-12-08T00:00:00Z").toEpochMilli(), due.begin)
        assertNull(due.end)
    }

    @Test
    fun multiDayEditorShowsLastOrgDateInBothTimeZones() {
        val stamp =
            parseOrg("a.org", "* Trip\nSCHEDULED: <2026-12-04 Fri>--<2026-12-06 Sun>")
                .entries
                .single()
                .dates
                .single()
        for (zone in listOf(ZoneId.of("Asia/Shanghai"), ZoneId.of("America/New_York"))) {
            val event = stamp.calendarEvent(zone)
            for (displayZone in listOf(zone, ZoneOffset.UTC)) {
                assertEquals(
                    stamp.date,
                    Instant.ofEpochMilli(event.begin).atZone(displayZone).toLocalDate(),
                )
                assertEquals(
                    stamp.end,
                    Instant.ofEpochMilli(requireNotNull(event.end))
                        .atZone(displayZone)
                        .toLocalDate(),
                )
            }
        }
    }

    @Test
    fun timedRepeatAndCompletionRelativeReminder() {
        fun event(token: String) =
            parseOrg("a.org", "* Reminder\nSCHEDULED: <2026-12-04 Fri 23:30-00:30 $token>")
                .entries
                .single()
                .dates
                .single()
                .calendarEvent(ZoneId.of("UTC"))
        assertEquals(3_600_000L, event("+1w").let { requireNotNull(it.end) - it.begin })
        assertEquals("FREQ=WEEKLY;INTERVAL=1", event("+1w").recurrence)
        assertNull(event(".+1w").recurrence)
    }
}
