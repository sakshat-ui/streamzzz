package com.streamzzz.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object YouTubeStats {

    private const val API = "https://www.googleapis.com/youtube/v3"

    private fun get(url: String, token: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "GET"
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Authorization", "Bearer $token")
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Pair(code, text)
        } finally {
            c.disconnect()
        }
    }

    // The id of the stream that is live right now on this channel ("" if none).
    fun activeBroadcastId(token: String): String {
        val (code, text) = get(
            "$API/liveBroadcasts?part=id&broadcastStatus=active&broadcastType=all",
            token
        )
        if (code != 200) return ""
        val items = JSONObject(text).optJSONArray("items") ?: return ""
        if (items.length() == 0) return ""
        return items.getJSONObject(0).optString("id")
    }

    // How many people are watching now. -1 when unknown.
    fun viewers(token: String, videoId: String): Int {
        val (code, text) = get("$API/videos?part=liveStreamingDetails&id=$videoId", token)
        if (code != 200) return -1
        val items = JSONObject(text).optJSONArray("items") ?: return -1
        if (items.length() == 0) return -1
        val d = items.getJSONObject(0).optJSONObject("liveStreamingDetails") ?: return -1
        return d.optString("concurrentViewers").toIntOrNull() ?: -1
    }
}
