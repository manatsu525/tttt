package io.manatsu.mockmap

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Place(
    val name: String,
    val lat: Double,
    val lon: Double
)

/**
 * 免密钥地名搜索，走 OpenStreetMap Nominatim。
 * 只在用户点“搜索”时发一次请求，不做后台轮询。
 */
object Nominatim {

    fun search(query: String, limit: Int = 6): List<Place> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=$limit" +
            "&accept-language=zh-CN,zh,en&q=$encoded"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty(
                "User-Agent",
                "MockMap/1.0 (Android; +https://github.com/manatsu525/tttt)"
            )
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (connection.responseCode !in 200..299) return emptyList()
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val array = JSONArray(body)
            val places = ArrayList<Place>()
            for (index in 0 until minOf(array.length(), limit)) {
                val item = array.optJSONObject(index) ?: continue
                val name = item.optString("display_name").trim()
                val lat = item.optString("lat").toDoubleOrNull() ?: continue
                val lon = item.optString("lon").toDoubleOrNull() ?: continue
                if (name.isNotEmpty() && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    places += Place(name, lat, lon)
                }
            }
            return places
        } finally {
            connection.disconnect()
        }
    }
}
