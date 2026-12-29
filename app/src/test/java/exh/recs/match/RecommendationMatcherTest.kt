package exh.recs.match

import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException

class RecommendationMatcherTest {
    private val queries = mutableListOf<String>()

    /** A source that finds titles containing the query. */
    private fun find(title: String, vararg otherTitles: String, source: List<String>) = runBlocking {
        queries.clear()
        RecommendationMatcher { query ->
            queries += query
            source.filter { it.contains(query, ignoreCase = true) }.map { SManga(url = it, title = it) }
        }.find(title, otherTitles.toList())
    }

    @Test
    fun `an exact title needs one search`() {
        val result = find("One-Punch Man", "Wanpanman", source = listOf("One-Punch Man Colored", "One-Punch Man"))
        assertEquals("One-Punch Man", result.match?.title)
        assertEquals(listOf("One-Punch Man"), queries)
    }

    @Test
    fun `other names are tried`() {
        val source = listOf("Shingeki no Kyojin", "Attack on Titan: Junior High")
        val result = find("Attack on Titan", "Shingeki no Kyojin", "進撃の巨人", source = source)
        assertEquals("Shingeki no Kyojin", result.match?.title)
        assertEquals("進撃の巨人", find("Attack on Titan", "進撃の巨人", source = listOf("進撃の巨人")).match?.title)
    }

    @Test
    fun `release wording and punctuation don't prevent a match`() {
        val source = listOf("Solo Leveling (Official)")
        assertEquals(source[0], find("Solo Leveling", source = source).match?.title)
        assertEquals("Spy x Family", find("SPY×FAMILY", "Spy X Family", source = listOf("Spy x Family")).match?.title)
        assertEquals("[Oshi no Ko]", find("[Oshi no Ko]", source = listOf("[Oshi no Ko]")).match?.title)
    }

    @Test
    fun `similar books are not opened`() {
        mapOf(
            "Monster" to "Monster Musume",
            "Overlord" to "Overlord II",
            "That Time I Got Reincarnated as a Slime" to "That Time I Got Reincarnated as a Slime 2",
        ).forEach { (title, other) ->
            val result = find(title, source = listOf(other))
            assertNull(result.match)
            assertEquals(title, result.query)
        }
    }

    @Test
    fun `without a match, results are shown for a query that has some`() {
        val result = find("Attack on Titan", "Shingeki no Kyojin", source = listOf("Shingeki no Kyojin: Before the Fall"))
        assertNull(result.match)
        assertEquals("Shingeki no Kyojin", result.query)
    }

    @Test
    fun `a failed search only matters if all fail`() {
        val matcher = RecommendationMatcher { query ->
            if (query != "Romaji") throw IOException("no results")
            listOf(SManga(url = "1", title = "Romaji"))
        }
        runBlocking { assertEquals("Romaji", matcher.find("English", listOf("Romaji")).match?.title) }
        assertThrows(IOException::class.java) { runBlocking { matcher.find("English", emptyList()) } }
    }
}
