package com.safecircle.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class SearchResult(val name: String, val address: String, val lat: Double, val lng: Double)

/**
 * Finds places by name with Nominatim, OpenStreetMap's free search (no key, no account).
 * Its usage policy: identify the app in the User-Agent, at most 1 request per second, and
 * no search-as-you-type. So we only search when the user presses the search button.
 */
object PlaceSearch {
    private const val URL_BASE = "https://nominatim.openstreetmap.org/search"
    // Nominatim asks apps to identify themselves; a project URL or contact can be added here.
    private const val USER_AGENT = "SafeCircle-Android/0.2"

    /** Results near ([nearLat], [nearLng]) come first when a position is known. */
    suspend fun search(query: String, nearLat: Double?, nearLng: Double?): List<SearchResult> = withContext(Dispatchers.IO) {
        val params = buildString {
            append("q=").append(URLEncoder.encode(query.trim(), "UTF-8"))
            append("&format=jsonv2&limit=6&addressdetails=0")
            if (nearLat != null && nearLng != null) {
                // Prefer (but don't limit to) a box of about ±50 km around the user.
                append("&viewbox=${nearLng - 0.5},${nearLat + 0.5},${nearLng + 0.5},${nearLat - 0.5}&bounded=0")
            }
        }
        val conn = URL("$URL_BASE?$params").openConnection() as HttpURLConnection
        try {
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept-Language", "en")
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            if (conn.responseCode != 200) error("Search failed (HTTP ${conn.responseCode})")
            parse(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    /** "Lajpat Nagar, South East Delhi, Delhi, 110024, India" -> name "Lajpat Nagar", address = the rest. */
    internal fun parse(body: String): List<SearchResult> {
        val arr = JSONArray(body)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val full = o.optString("display_name")
            val name = o.optString("name").ifBlank { full.substringBefore(",") }
            SearchResult(
                name = name,
                address = full.removePrefix(name).trimStart(',', ' '),
                lat = o.getString("lat").toDouble(),
                lng = o.getString("lon").toDouble(),
            )
        }
    }
}
