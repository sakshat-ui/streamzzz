package com.streamzzz.app

import android.content.SharedPreferences
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object YouTubeApi {

    class ApiException(message: String) : Exception(message)

    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val url: String,
        val intervalSec: Int,
        val expiresSec: Int
    )

    data class Tokens(val access: String, val refresh: String?, val expiresInSec: Long)

    data class LiveInfo(val rtmpUrl: String, val broadcastId: String, val liveChatId: String)

    private const val SCOPE = "https://www.googleapis.com/auth/youtube"
    private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    private const val DEVICE_URL = "https://oauth2.googleapis.com/device/code"
    private const val API = "https://www.googleapis.com/youtube/v3"

    // ------------------------------------------------------------ http

    private fun call(
        method: String,
        url: String,
        body: String?,
        contentType: String,
        bearer: String?
    ): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Accept", "application/json")
            if (bearer != null) c.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", contentType)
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

    private fun form(url: String, fields: Map<String, String>): Pair<Int, String> {
        val body = fields.entries.joinToString("&") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        return call("POST", url, body, "application/x-www-form-urlencoded", null)
    }

    private fun post(url: String, token: String, json: String, fallback: String): JSONObject {
        val (code, text) = call("POST", url, json, "application/json; charset=UTF-8", token)
        if (code !in 200..299) throw ApiException(errorMessage(text, fallback))
        return JSONObject(text)
    }

    private fun errorMessage(text: String, fallback: String): String {
        try {
            val j = JSONObject(text)
            val e = j.opt("error")
            if (e is JSONObject) {
                val reason = e.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty()
                return when (reason) {
                    "liveStreamingNotEnabled" ->
                        "Live streaming is not enabled on this channel. Enable it in YouTube Studio (it can take up to 24 hours)."
                    "quotaExceeded", "dailyLimitExceeded" ->
                        "The YouTube API limit is reached for today. Try again tomorrow."
                    "insufficientPermissions" ->
                        "Permission is missing. Disconnect and connect YouTube again."
                    else -> e.optString("message", fallback)
                }
            }
            if (e is String) return j.optString("error_description", e)
        } catch (ignored: Exception) {
        }
        return fallback
    }

    // ------------------------------------------------------------ sign-in

    fun startDeviceFlow(clientId: String): DeviceCode {
        val (code, text) = form(DEVICE_URL, mapOf("client_id" to clientId, "scope" to SCOPE))
        if (code != 200) throw ApiException(errorMessage(text, "Could not start the sign-in."))
        val j = JSONObject(text)
        return DeviceCode(
            j.getString("device_code"),
            j.getString("user_code"),
            j.optString("verification_url", "https://www.google.com/device"),
            j.optInt("interval", 5),
            j.optInt("expires_in", 1800)
        )
    }

    // Returns tokens when the user approved, null while still waiting.
    fun pollDeviceToken(clientId: String, secret: String, deviceCode: String): Tokens? {
        val (code, text) = form(
            TOKEN_URL,
            mapOf(
                "client_id" to clientId,
                "client_secret" to secret,
                "device_code" to deviceCode,
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"
            )
        )
        val j = JSONObject(text)
        if (code == 200) {
            return Tokens(
                j.getString("access_token"),
                j.optString("refresh_token").ifEmpty { null },
                j.optLong("expires_in", 3600)
            )
        }
        when (j.optString("error")) {
            "authorization_pending", "slow_down" -> return null
            "access_denied" -> throw ApiException("Sign-in was cancelled.")
            "expired_token" -> throw ApiException("The code expired. Tap Connect YouTube again.")
            else -> throw ApiException(errorMessage(text, "Sign-in failed."))
        }
    }

    fun saveTokens(p: SharedPreferences, t: Tokens) {
        val e = p.edit()
            .putString("yt_access", t.access)
            .putLong("yt_expiry", System.currentTimeMillis() + t.expiresInSec * 1000)
        if (t.refresh != null) e.putString("yt_refresh", t.refresh)
        e.apply()
    }

    fun isConnected(p: SharedPreferences) = !p.getString("yt_refresh", null).isNullOrEmpty()

    fun disconnect(p: SharedPreferences) {
        p.edit()
            .remove("yt_access")
            .remove("yt_refresh")
            .remove("yt_expiry")
            .remove("yt_channel")
            .apply()
    }

    fun validAccessToken(p: SharedPreferences): String {
        val access = p.getString("yt_access", null)
        val expiry = p.getLong("yt_expiry", 0L)
        if (access != null && System.currentTimeMillis() < expiry - 60_000) return access

        val refresh = p.getString("yt_refresh", null)
            ?: throw ApiException("YouTube is not connected.")
        val (code, text) = form(
            TOKEN_URL,
            mapOf(
                "client_id" to (p.getString("g_id", "") ?: ""),
                "client_secret" to (p.getString("g_secret", "") ?: ""),
                "refresh_token" to refresh,
                "grant_type" to "refresh_token"
            )
        )
        if (code != 200) {
            throw ApiException(errorMessage(text, "Could not refresh the YouTube sign-in. Connect again."))
        }
        val j = JSONObject(text)
        val newAccess = j.getString("access_token")
        p.edit()
            .putString("yt_access", newAccess)
            .putLong("yt_expiry", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000)
            .apply()
        return newAccess
    }

    // ------------------------------------------------------------ youtube

    fun channelName(token: String): String {
        val (code, text) = call("GET", "$API/channels?part=snippet&mine=true", null, "", token)
        if (code != 200) throw ApiException(errorMessage(text, "Could not read your YouTube channel."))
        val items = JSONObject(text).optJSONArray("items")
        if (items == null || items.length() == 0) {
            throw ApiException("No YouTube channel was found for this Google account.")
        }
        return items.getJSONObject(0).getJSONObject("snippet").getString("title")
    }

    // Creates a broadcast + stream, links them, and returns the RTMP address.
    // The broadcast goes live by itself when the video starts arriving.
    fun createLive(token: String, title: String, description: String, privacy: String): LiveInfo {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        val start = fmt.format(Date(System.currentTimeMillis() + 10_000))

        val broadcastBody = JSONObject()
            .put(
                "snippet",
                JSONObject()
                    .put("title", title)
                    .put("description", description)
                    .put("scheduledStartTime", start)
            )
            .put(
                "status",
                JSONObject()
                    .put("privacyStatus", privacy)
                    .put("selfDeclaredMadeForKids", false)
            )
            .put(
                "contentDetails",
                JSONObject()
                    .put("enableAutoStart", true)
                    .put("enableAutoStop", true)
                    .put("enableDvr", true)
                    .put("latencyPreference", "low")
                    .put("monitorStream", JSONObject().put("enableMonitorStream", false))
            )
        val broadcast = post(
            "$API/liveBroadcasts?part=snippet,status,contentDetails",
            token,
            broadcastBody.toString(),
            "Could not create the live broadcast."
        )
        val broadcastId = broadcast.getString("id")
        val chatId = broadcast.optJSONObject("snippet")?.optString("liveChatId").orEmpty()

        val streamBody = JSONObject()
            .put("snippet", JSONObject().put("title", "Streamzzz stream"))
            .put(
                "cdn",
                JSONObject()
                    .put("ingestionType", "rtmp")
                    .put("resolution", "variable")
                    .put("frameRate", "variable")
            )
            .put("contentDetails", JSONObject().put("isReusable", false))
        val stream = post(
            "$API/liveStreams?part=snippet,cdn,contentDetails",
            token,
            streamBody.toString(),
            "Could not create the stream."
        )
        val streamId = stream.getString("id")
        val info = stream.getJSONObject("cdn").getJSONObject("ingestionInfo")
        val address = info.getString("ingestionAddress")
        val key = info.getString("streamName")

        post(
            "$API/liveBroadcasts/bind?id=$broadcastId&part=id,contentDetails&streamId=$streamId",
            token,
            "",
            "Could not link the stream to the broadcast."
        )

        return LiveInfo(address.trimEnd('/') + "/" + key, broadcastId, chatId)
    }
}
