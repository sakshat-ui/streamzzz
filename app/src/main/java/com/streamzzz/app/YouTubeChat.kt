package com.streamzzz.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object YouTubeChat {

    data class Page(
        val messages: List<Pair<String, String>>,
        val nextPageToken: String?,
        val pollingMs: Long
    )

    private const val API = "https://www.googleapis.com/youtube/v3"

    private fun call(method: String, url: String, body: String?, token: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Pair(code, text)
        } finally {
            c.disconnect()
        }
    }

    private fun errorMessage(text: String, fallback: String): String {
        try {
            val e = JSONObject(text).optJSONObject("error") ?: return fallback
            val reason = e.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty()
            return when (reason) {
                "liveChatNotFound", "liveChatEnded", "liveChatDisabled" ->
                    "Chat will appear once the stream is live."
                "rateLimitExceeded", "userRateLimitExceeded" ->
                    "Sending too fast. Wait a few seconds."
                "quotaExceeded", "dailyLimitExceeded" ->
                    "The YouTube API limit is reached for today."
                "insufficientPermissions" ->
                    "Permission is missing. Disconnect and connect YouTube again."
                else -> e.optString("message", fallback)
            }
        } catch (ignored: Exception) {
            return fallback
        }
    }

    // Finds the chat of the stream that is live right now on this channel.
    fun activeChatId(token: String): String {
        val (code, text) = call(
            "GET",
            "$API/liveBroadcasts?part=snippet&broadcastStatus=active&broadcastType=all",
            null,
            token
        )
        if (code != 200) throw YouTubeApi.ApiException(errorMessage(text, "Could not find your live stream."))
        val items = JSONObject(text).optJSONArray("items") ?: return ""
        if (items.length() == 0) return ""
        return items.getJSONObject(0).optJSONObject("snippet")?.optString("liveChatId").orEmpty()
    }

    fun list(token: String, chatId: String, pageToken: String?): Page {
        var url = "$API/liveChat/messages?part=snippet,authorDetails&maxResults=200" +
            "&liveChatId=" + URLEncoder.encode(chatId, "UTF-8")
        if (!pageToken.isNullOrEmpty()) url += "&pageToken=" + URLEncoder.encode(pageToken, "UTF-8")

        val (code, text) = call("GET", url, null, token)
        if (code != 200) throw YouTubeApi.ApiException(errorMessage(text, "Could not load the chat."))

        val j = JSONObject(text)
        val out = ArrayList<Pair<String, String>>()
        val items = j.optJSONArray("items")
        if (items != null) {
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val sn = item.optJSONObject("snippet") ?: continue
                val msg = sn.optString("displayMessage")
                if (msg.isEmpty()) continue
                val author = item.optJSONObject("authorDetails")?.optString("displayName").orEmpty()
                out.add(Pair(author.ifEmpty { "Viewer" }, msg))
            }
        }
        return Page(
            out,
            j.optString("nextPageToken").ifEmpty { null },
            j.optLong("pollingIntervalMillis", 6000L)
        )
    }

    fun send(token: String, chatId: String, message: String) {
        val body = JSONObject()
            .put(
                "snippet",
                JSONObject()
                    .put("liveChatId", chatId)
                    .put("type", "textMessageEvent")
                    .put("textMessageDetails", JSONObject().put("messageText", message))
            )
            .toString()
        val (code, text) = call("POST", "$API/liveChat/messages?part=snippet", body, token)
        if (code !in 200..299) throw YouTubeApi.ApiException(errorMessage(text, "Could not send the message."))
    }
}
