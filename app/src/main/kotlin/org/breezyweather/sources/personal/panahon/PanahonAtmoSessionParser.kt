package org.breezyweather.sources.personal.panahon

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

data class PanahonSessionMeta(
    val csrfToken: String,
    val nwpRuns: Map<String, String>,
    val fallbackInit: String?,
)

/**
 * Extracts CSRF token and active NWP run initialization timestamps from `https://panahon.gov.ph/` HTML.
 */
object PanahonAtmoSessionParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val CSRF_META_REGEX = Regex(
        """<meta\b[^>]*\bname\s*=\s*["']csrf-token["'][^>]*\bcontent\s*=\s*["']([^"']+)["']""",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val CSRF_META_ALT_REGEX = Regex(
        """<meta\b[^>]*\bcontent\s*=\s*["']([^"']+)["'][^>]*\bname\s*=\s*["']csrf-token["']""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val NWP_RUNS_REGEX = Regex(
        """<meta\b[^>]*\bname\s*=\s*["']nwp-runs["'][^>]*\bcontent\s*=\s*(['"])(.*?)\1""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val NWP_RUNS_ALT_REGEX = Regex(
        """<meta\b[^>]*\bcontent\s*=\s*(['"])(.*?)\1[^>]*\bname\s*=\s*["']nwp-runs["']""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val FORECAST_INIT_REGEX = Regex(
        """id\s*=\s*["']forecastInitialization["'][^>]*>([^<]+)<""",
        setOf(RegexOption.IGNORE_CASE)
    )

    fun parseHomepageHtml(html: String): PanahonSessionMeta? {
        if (html.isBlank()) return null

        val csrfToken = (CSRF_META_REGEX.find(html) ?: CSRF_META_ALT_REGEX.find(html))
            ?.groupValues
            ?.getOrNull(1)
            ?.let(::decodeHtmlEntities)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null

        val rawNwpRuns = (NWP_RUNS_REGEX.find(html) ?: NWP_RUNS_ALT_REGEX.find(html))
            ?.groupValues
            ?.getOrNull(2)
            ?.let(::decodeHtmlEntities)
            ?.trim()

        val nwpRuns = parseNwpRunsJson(rawNwpRuns)

        val fallbackInit = FORECAST_INIT_REGEX.find(html)
            ?.groupValues
            ?.getOrNull(1)
            ?.let(::decodeHtmlEntities)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        return PanahonSessionMeta(
            csrfToken = csrfToken,
            nwpRuns = nwpRuns,
            fallbackInit = fallbackInit
        )
    }

    fun resolveInitForModel(meta: PanahonSessionMeta, model: String): String? {
        return meta.nwpRuns[model]?.takeIf { it.isNotBlank() }
            ?: meta.fallbackInit?.takeIf { it.isNotBlank() }
            ?: meta.nwpRuns.values.firstOrNull { it.isNotBlank() }
    }

    private fun parseNwpRunsJson(rawJson: String?): Map<String, String> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = json.decodeFromString(JsonObject.serializer(), rawJson)
            buildMap {
                obj.forEach { (key, value) ->
                    val str = value.jsonPrimitive.content.trim()
                    if (str.isNotEmpty()) {
                        put(key, str)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&quot;", "\"")
            .replace("&#34;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }
}
