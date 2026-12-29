package exh.recs.sources

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.await
import exh.pref.MangaBrainPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException

class MangaBrainException(val code: Int, message: String) : IOException(message)

/**
 * Requests [url] with the configured token and profile. Failures carry the reason the server
 * gives, e.g. that a title has no embedding yet, which the status code alone doesn't tell.
 */
suspend fun OkHttpClient.getMangaBrain(prefs: MangaBrainPreferences, url: String): Response {
    val request = GET(url).newBuilder().apply {
        prefs.apiToken().get().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") }
        prefs.profile().get().trim().takeIf { it.isNotEmpty() }?.let { header("X-Profile", it) }
    }.build()
    val response = newCall(request).await()
    if (response.isSuccessful) return response
    throw response.use {
        MangaBrainException(it.code, mangaBrainErrorDetail(it.body.string()) ?: "HTTP error ${it.code}")
    }
}

/** The reason is `{"detail": "..."}`, or a list of `{"msg": "..."}` when a parameter is invalid. */
internal fun mangaBrainErrorDetail(body: String): String? = runCatching {
    when (val detail = Json.parseToJsonElement(body).jsonObject["detail"]) {
        is JsonPrimitive -> detail.content
        is JsonArray -> detail.joinToString("; ") { it.jsonObject.getValue("msg").jsonPrimitive.content }
        else -> null
    }
}.getOrNull()?.ifBlank { null }
