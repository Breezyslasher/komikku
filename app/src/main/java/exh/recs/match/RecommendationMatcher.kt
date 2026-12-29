package exh.recs.match

import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.browse.source.SourcesScreen
import tachiyomi.core.common.util.QuerySanitizer.sanitize
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Other names of recommended titles by their url, for recommenders that send them. A [Manga] has no
 * place for them. Kept in memory only: without them, matching still has the main title.
 */
object RecommendationTitles {
    private val titles = ConcurrentHashMap<String, List<String>>()

    operator fun get(url: String): List<String> = titles[url].orEmpty()

    operator fun set(url: String, otherTitles: List<String>) {
        titles[url] = otherTitles
    }
}

/** Finds [manga], a recommendation that isn't tied to a source, in the source the user picks. */
fun recommendationSearchConfig(manga: Manga) = SourcesScreen.SmartSearchConfig(
    origTitle = manga.ogTitle,
    otherTitles = RecommendationTitles[manga.url],
    isRecommendation = true,
)

/**
 * Finds a recommended title in a source, by any of its names.
 *
 * Unlike the smart search used for merging, it only settles for a strong match: opening a similarly
 * named book is worse than letting the user choose from the source's results.
 */
class RecommendationMatcher(private val search: suspend (String) -> List<SManga>) {
    /** [match] is null when nothing was close enough; [query] is then the best one to show results for. */
    data class Result(val match: SManga?, val query: String)

    suspend fun find(title: String, otherTitles: List<String>): Result {
        val names = (listOf(title) + otherTitles).filter { it.isNotBlank() }.distinct()
        var queryWithResults: String? = null
        var failure: Exception? = null
        var searched = false

        // One at a time, to stop at the first match instead of flooding the source with requests.
        for (query in queriesFor(title, otherTitles)) {
            val results = try {
                search(query.sanitize()).also { searched = true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Some sources fail when there are no results, or for names in another script.
                failure = failure ?: e
                continue
            }
            if (results.isNotEmpty() && queryWithResults == null) queryWithResults = query
            bestMatch(names, results)?.let { return Result(it, query) }
        }

        if (!searched) failure?.let { throw it }
        return Result(null, queryWithResults ?: title)
    }

    private fun queriesFor(title: String, otherTitles: List<String>): List<String> {
        val stripped = stripReleaseWording(title)
        // For sources that only find titles by a few words, or stumble over punctuation.
        val longestWords = titleWords(stripped)
            .sortedByDescending { it.length }
            .take(2)
            .joinToString(" ")
        return (listOf(title, stripped) + otherTitles.take(MAX_OTHER_TITLES) + longestWords)
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun bestMatch(names: List<String>, results: List<SManga>): SManga? {
        return results
            .map { manga ->
                val found = manga.originalTitle
                Candidate(
                    manga = manga,
                    similarity = names.maxOf { titleSimilarity(stripReleaseWording(it), stripReleaseWording(found)) },
                    // Prefers the plain release over e.g. a colored one.
                    fullSimilarity = names.maxOf { titleSimilarity(it, found) },
                )
            }
            .filter { it.similarity >= STRONG_TITLE_MATCH }
            .maxWithOrNull(compareBy({ it.similarity }, { it.fullSimilarity }))
            ?.manga
    }

    private class Candidate(val manga: SManga, val similarity: Double, val fullSimilarity: Double)

    private companion object {
        const val MAX_OTHER_TITLES = 3
    }
}
