package dev.orgagenda.core

import kotlin.test.*

class FileSearchTest {
    @Test
    fun ranksExactNamesPrefixesAndSubsequences() {
        val paths =
            listOf(
                "2025/revised-draft-of-manual.md",
                "b/README.md",
                "a/README.md",
                "archive/old-readme.md",
                "root/Readme.md.bak",
            )
        assertEquals(
            listOf("a/README.md", "b/README.md", "root/Readme.md.bak", "archive/old-readme.md"),
            searchFilePaths(paths.asSequence(), " ReAdMe.MD "),
        )
        assertEquals(
            listOf(
                "a/README.md",
                "b/README.md",
                "root/Readme.md.bak",
                "archive/old-readme.md",
                "2025/revised-draft-of-manual.md",
            ),
            searchFilePaths(paths.asSequence(), "rdm"),
        )
    }

    @Test
    fun combinesPathAndFilenameTermsAndSupportsChinese() {
        val paths = listOf("archive/会议纪要.org", "团队/会议纪要.org", "团队/图表.png", "x/会议记录.txt")
        assertEquals(listOf(paths[1]), searchFilePaths(paths.asSequence(), "会要   团队"))
        assertEquals(listOf(paths[1]), searchFilePaths(paths.asSequence(), "团/会要"))
        assertEquals(listOf(paths[0]), searchFilePaths(paths.asSequence(), "archive/会议纪要.org"))
        assertTrue(searchFilePaths(paths.asSequence(), "要会").isEmpty())
        assertTrue(searchFilePaths(paths.asSequence(), "  ").isEmpty())
    }
}
