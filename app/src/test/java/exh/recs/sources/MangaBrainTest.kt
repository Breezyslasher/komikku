package exh.recs.sources

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MangaBrainTest {

    private fun MangaBrainFilters.toUrl() = applyTo("http://host/recommend/1".toHttpUrl().newBuilder()).build()

    @Test
    fun `default filters only send weights`() {
        assertEquals(setOf("w_semantic", "w_tags", "w_genres"), MangaBrainFilters().toUrl().queryParameterNames)
    }

    @Test
    fun `choosing a format searches across media`() {
        val url = MangaBrainFilters(formats = setOf("ONE_SHOT", "NOVEL")).toUrl()
        assertEquals(listOf("ONE_SHOT", "NOVEL"), url.queryParameterValues("format"))
        assertEquals("true", url.queryParameter("cross_media"))
    }

    @Test
    fun `chapter limits and lists are sent, invalid limits are not`() {
        val url = MangaBrainFilters(minChapters = 10, maxChapters = 0, excludeLists = setOf("yamtrack", "kitsu")).toUrl()
        assertEquals("10", url.queryParameter("min_chapters"))
        assertNull(url.queryParameter("max_chapters"))
        assertEquals(listOf("yamtrack", "kitsu"), url.queryParameterValues("exclude_list"))
    }

    @Test
    fun `errors show the server's reason`() {
        assertEquals("missing or invalid access token", mangaBrainErrorDetail("""{"detail":"missing or invalid access token"}"""))
        assertEquals(
            "Input should be greater than or equal to 1",
            mangaBrainErrorDetail(
                """{"detail":[{"loc":["query","min_chapters"],"msg":"Input should be greater than or equal to 1"}]}""",
            ),
        )
        assertNull(mangaBrainErrorDetail("<html></html>"))
    }

    @Test
    fun `only exact titles count, ignoring case and punctuation`() {
        val spinOff = MBMedia(id = 1, title = "Monster Musume")
        val manga = MBMedia(id = 2, title = "MONSTER", synonyms = listOf("Naoki Urasawa's Monster"))
        val novel = MBMedia(id = 3, title = "Monster")
        val results = listOf(spinOff, manga, novel)

        assertEquals(manga, findExactTitle("Monster", results))
        assertEquals(manga, findExactTitle("Naoki Urasawa’s Monster!", results))
        assertNull(findExactTitle("Monster M", results))
        assertNull(findExactTitle("???", results))
    }

    @Test
    fun `a differently romanized title is found, other books are not`() {
        val book = MBMedia(id = 1, title = "Kami-sama no Kiss de Neochi Suru")
        val other = MBMedia(id = 2, title = "Kamisama Hajimemashita", titleEnglish = "Kamisama Kiss")

        assertEquals(book, findSimilarTitle("Kamisama no Kiss de Oneochi suru", listOf(other, book)))
        assertNull(findSimilarTitle("Kamisama no Kiss de Oneochi suru", listOf(other)))
        assertNull(findSimilarTitle("Kamisama no Kiss de Neochi Suru 2", listOf(book)))
    }
}
