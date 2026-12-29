package exh.recs.sources

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.network.parseAs
import eu.kanade.tachiyomi.source.model.SManga
import exh.pref.MangaBrainPreferences
import exh.recs.match.RecommendationTitles
import exh.recs.match.STRONG_TITLE_MATCH
import exh.recs.match.normalizeTitle
import exh.recs.match.stripReleaseWording
import exh.recs.match.titleSimilarity
import exh.recs.match.titleWords
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.i18n.sy.SYMR
import uy.kohesive.injekt.injectLazy

class MangaBrainPagingSource(manga: Manga) : TrackerRecommendationPagingSource(
    // endpoint is the user-configured base URL; resolved lazily so preference reads happen off the ctor.
    endpoint = "",
    manga = manga,
) {
    private val prefs: MangaBrainPreferences by injectLazy()
    private val getTracks: GetTracks by injectLazy()

    override val name: String
        get() = "MangaBrain"

    override val category: StringResource
        get() = SYMR.strings.similar_titles

    override val associatedTrackerId: Long
        get() = trackerManager.myAnimeList.id

    private fun baseUrl(): String = prefs.baseUrl().get().trimEnd('/')

    private fun currentFilters(): MangaBrainFilters =
        MangaBrainSessionFilters[manga.id] ?: MangaBrainFilters.fromPreferences(prefs)

    override suspend fun getRecsById(id: String): List<SManga> = getRecs(malId = id)

    override suspend fun getRecsBySearch(search: String): List<SManga> = getRecs(malId = null)

    /** Identifies the book by AniList id, then MAL id, then title, until MangaBrain knows it. */
    private suspend fun getRecs(malId: String?): List<SManga> {
        val base = baseUrl().ifEmpty { return emptyList() }
        val filters = currentFilters()

        // MangaBrain's ids for manga are AniList's, so there is nothing to look up.
        getTracks.await(manga.id).find { it.trackerId == trackerManager.aniList.id }?.remoteId
            ?.let { id -> nullIfNotFound { fetchRecommendations(base, id, filters) } }
            ?.let { return it }

        val seedId = malId?.let { nullIfNotFound { findByMalId(base, it) } }
            ?: findByTitle(base, manga.ogTitle, filters)
            ?: return emptyList()
        return fetchRecommendations(base, seedId, filters)
    }

    private suspend fun findByMalId(base: String, malId: String): Long {
        val url = "$base/search/by-mal/$malId".toHttpUrl().newBuilder()
            .addQueryParameter("type", "manga")
            // Only finds the book being read. Whether adult titles are recommended is up to the filters.
            .addQueryParameter("adult", "true")
            .build()
        return with(json) { client.getMangaBrain(prefs, url.toString()).parseAs<MBMedia>() }.id
    }

    private suspend fun findByTitle(base: String, title: String, filters: MangaBrainFilters): Long? {
        // Brackets can belong to the title, so the full one goes first.
        val guesses = listOf(title, stripReleaseWording(title)).distinct().mapNotNull { query ->
            val results = searchByTitle(base, query, filters)
            findExactTitle(query, results)?.let { return it.id }
            results.firstOrNull()
        }
        return (guesses.firstOrNull() ?: findMisspelledTitle(base, stripReleaseWording(title), filters))?.id
    }

    /**
     * MangaBrain only finds titles containing every word, so one romanized differently ("Oneochi"
     * for "Neochi") hides the book. Leaves out a word at a time and compares the whole title instead.
     */
    private suspend fun findMisspelledTitle(base: String, title: String, filters: MangaBrainFilters): MBMedia? {
        val words = titleWords(title)
        if (words.size < 2) return null
        return words.indices
            // Longer words are more likely to be the problem.
            .sortedByDescending { words[it].length }
            .take(MAX_LEFT_OUT_WORDS)
            .firstNotNullOfOrNull { leftOut ->
                val query = words.filterIndexed { index, _ -> index != leftOut }.joinToString(" ")
                findSimilarTitle(title, searchByTitle(base, query, filters))
            }
    }

    private suspend fun searchByTitle(base: String, title: String, filters: MangaBrainFilters): List<MBMedia> {
        if (title.isBlank()) return emptyList()
        return coroutineScope {
            // Light novels and one shots are media of their own. Searching without a medium would
            // cover them too, but also anime, films and books.
            SEED_MEDIUMS.map { medium ->
                async {
                    val url = "$base/search".toHttpUrl().newBuilder()
                        .addQueryParameter("q", title)
                        .addQueryParameter("medium", medium)
                        // Many titles can contain a short one, and the exact match isn't always first.
                        .addQueryParameter("limit", "100")
                        .apply { if (filters.includeAdult) addQueryParameter("adult", "true") }
                        .build()
                    with(json) { client.getMangaBrain(prefs, url.toString()).parseAs<MBSearchResponse>() }.results
                }
            }.awaitAll().flatten()
        }
    }

    private suspend fun <T> nullIfNotFound(block: suspend () -> T): T? = try {
        block()
    } catch (e: MangaBrainException) {
        if (e.code != 404) throw e
        null
    }

    private suspend fun fetchRecommendations(base: String, brainId: Long, filters: MangaBrainFilters): List<SManga> {
        val recommendUrl = filters.applyTo("$base/recommend/$brainId".toHttpUrl().newBuilder()).build()
        val response = with(json) {
            client.getMangaBrain(prefs, recommendUrl.toString()).parseAs<MBRecommendResponse>()
        }
        return response.results.map { it.media.toSManga() }
    }

    private fun MBMedia.toSManga(): SManga {
        val displayTitle = titleEnglish ?: title ?: titleNative ?: "Untitled"
        // Recommendations get piped through SmartSearch; the url here is a stable identifier
        // and a link the user can open outside komikku.
        val url = idMal?.let { "https://myanimelist.net/manga/$it" }
            ?: links.firstOrNull()?.url
            ?: "mangabrain://title/$id"
        RecommendationTitles[url] = allTitles() - displayTitle
        return SManga(
            title = displayTitle,
            url = url,
            thumbnail_url = coverImageLarge ?: coverImage,
            description = description,
            genre = (genres + tags).joinToString(", ").takeIf { it.isNotBlank() },
            status = mangaStatusFromMangaBrain(status),
            initialized = true,
        )
    }

    private fun mangaStatusFromMangaBrain(raw: String?): Int = when (raw?.lowercase()) {
        "finished", "completed" -> SManga.COMPLETED
        "releasing", "ongoing", "in_progress" -> SManga.ONGOING
        "hiatus" -> SManga.ON_HIATUS
        "cancelled", "canceled" -> SManga.CANCELLED
        else -> SManga.UNKNOWN
    }
}

// In order of preference: a manga and the novel it adapts usually share their title.
private val SEED_MEDIUMS = listOf("manga", "light_novel", "one_shot")

private const val MAX_LEFT_OUT_WORDS = 8

/** The first of [results] with exactly this title, ignoring case and punctuation. */
internal fun findExactTitle(title: String, results: List<MBMedia>): MBMedia? {
    val wanted = normalizeTitle(title).ifEmpty { return null }
    return results.find { media ->
        media.allTitles().any { normalizeTitle(it) == wanted }
    }
}

/** The one of [results] most like [title], if it is close enough to be the same title. */
internal fun findSimilarTitle(title: String, results: List<MBMedia>): MBMedia? = results
    .map { media -> media to (media.allTitles().maxOfOrNull { titleSimilarity(title, it) } ?: 0.0) }
    .filter { (_, similarity) -> similarity >= STRONG_TITLE_MATCH }
    .maxByOrNull { (_, similarity) -> similarity }
    ?.first

@Serializable
internal data class MBMedia(
    val id: Long,
    @SerialName("id_mal") val idMal: Long? = null,
    val medium: String? = null,
    val title: String? = null,
    @SerialName("title_english") val titleEnglish: String? = null,
    @SerialName("title_native") val titleNative: String? = null,
    val synonyms: List<String> = emptyList(),
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val format: String? = null,
    val status: String? = null,
    @SerialName("cover_image") val coverImage: String? = null,
    @SerialName("cover_image_large") val coverImageLarge: String? = null,
    @SerialName("average_score") val averageScore: Int? = null,
    val links: List<MBLink> = emptyList(),
)

@Serializable
internal data class MBLink(
    val url: String,
)

/** Every name of the title, the ones sources most likely use first. */
private fun MBMedia.allTitles(): List<String> =
    (listOfNotNull(titleEnglish, title, titleNative) + synonyms).filter { it.isNotBlank() }.distinct()

@Serializable
internal data class MBRecommendItem(
    val media: MBMedia,
    val similarity: Double? = null,
)

@Serializable
internal data class MBRecommendResponse(
    val seed: MBMedia? = null,
    val results: List<MBRecommendItem> = emptyList(),
)

@Serializable
internal data class MBSearchResponse(
    val results: List<MBMedia> = emptyList(),
)
