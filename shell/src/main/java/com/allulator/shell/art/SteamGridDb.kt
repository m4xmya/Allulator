package com.allulator.shell.art

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One request: an address and its headers, answered with the body. Throws [HttpError] for an answer that is not 200. */
fun interface Http { fun get(url: String, headers: Map<String, String>): ByteArray }

class HttpError(val code: Int) : IOException("The server answered $code") {
    val badKey: Boolean get() = code == 401 || code == 403
}

/** Plain https. Pictures and lists are small: more than [MAX] bytes is refused. */
object WebHttp : Http {
    private const val MAX = 20 * 1024 * 1024
    override fun get(url: String, headers: Map<String, String>): ByteArray {
        if (!url.startsWith("https://")) throw IOException("Not a secure address")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            headers.forEach(c::setRequestProperty)
            if (c.responseCode != 200) throw HttpError(c.responseCode)
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX) throw IOException("The picture is too large")
                }
            }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }
}

/**
 * Covers and banners from steamgriddb.com, with the person's own key. Only the game's title, or the text the person looks for, is sent, and
 * nothing at all without a key.
 * Blocking.
 */
class SteamGridDb(private val key: String, private val http: Http = WebHttp) {
    class Art(val cover: ByteArray?, val banner: ByteArray?)
    /** A cover of the game that the site has as number [game]. */
    class Cover(val game: Int, val name: String, val url: String, val small: String)

    /** @throws HttpError 401 for a key that is not valid */
    fun find(title: String): Art {
        val game = games(title).optJSONObject(0)?.optInt("id") ?: return Art(null, null)
        val cover = picture("grids/game/$game?styles=alternate&dimensions=600x900&types=static") ?: picture("grids/game/$game?dimensions=600x900&types=static")
        return Art(cover, banner(game))
    }

    /** The covers of the games that [text] may mean, the likeliest game first. @throws HttpError 401 for a key that is not valid */
    fun covers(text: String): List<Cover> = games(text).objects().take(GAMES).flatMap { game ->
        val id = game.optInt("id")
        data("grids/game/$id?dimensions=600x900&types=static").objects().filter { it.optString("url").isNotEmpty() }.take(COVERS)
            .map { Cover(id, game.optString("name"), it.optString("url"), it.optString("thumb").ifEmpty { it.optString("url") }) }
    }

    fun banner(game: Int): ByteArray? = picture("grids/game/$game?dimensions=920x430&types=static") ?: picture("grids/game/$game?dimensions=460x215&types=static")

    /** One of the site's pictures. The key goes to the API only, not to the pictures' server. */
    fun load(url: String): ByteArray = http.get(url, emptyMap())

    private fun games(text: String) = data("search/autocomplete/" + URLEncoder.encode(text.trim(), "UTF-8").replace("+", "%20"))

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

    private fun picture(path: String): ByteArray? {
        val url = data(path).optJSONObject(0)?.optString("url").orEmpty()
        return if (url.isEmpty()) null else load(url)
    }

    private fun data(path: String): JSONArray {
        val text = try {
            String(http.get(API + path, mapOf("Authorization" to "Bearer $key")))
        } catch (e: HttpError) {
            if (e.code == 404) return JSONArray() else throw e   // 404: it knows no such game or picture
        }
        return try {
            when (val data = JSONObject(text).opt("data")) {
                is JSONArray -> data
                is JSONObject -> JSONArray().put(data)
                else -> JSONArray()
            }
        } catch (e: JSONException) {
            throw IOException("The answer could not be read")
        }
    }

    private companion object {
        const val API = "https://www.steamgriddb.com/api/v2/"
        /** How many games a search shows, and how many covers of each. */
        const val GAMES = 6
        const val COVERS = 9
    }
}
