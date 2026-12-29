package exh.recs.match

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TitleCleanerTest {

    @Test
    fun `release wording is stripped from titles`() {
        mapOf(
            "Bleach (Official)" to "Bleach",
            "[Colored] One Piece" to "One Piece",
            "Solo Leveling (Official (EN)) [Webtoon]" to "Solo Leveling",
            "One Piece - Digital Colored Comics" to "One Piece",
            "Jujutsu Kaisen Official Colored" to "Jujutsu Kaisen",
            "Tower of God: Full Color Edition" to "Tower of God",
            "【フルカラー】寝取られ" to "寝取られ",
        ).forEach { (title, expected) -> assertEquals(expected, stripReleaseWording(title)) }
    }

    @Test
    fun `real titles are left alone`() {
        listOf("[Oshi no Ko]", "Life in Color", "The Unofficial", "Colored", "Re:Zero", "Official", "Limited Edition")
            .forEach { assertEquals(it, stripReleaseWording(it)) }
    }
}
