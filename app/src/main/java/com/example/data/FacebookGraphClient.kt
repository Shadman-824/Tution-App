package com.example.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "FacebookGraphClient"
private const val PREFS_NAME = "tutorscout_local_integrations"
private const val KEY_FB_TOKEN = "meta_graph_access_token"

/**
 * Optional on-device Facebook Graph API client.
 * Access tokens are kept strictly in app-private local SharedPreferences — never written to Firestore.
 * Meta Graph API requires an authorized user/group token with approved permissions to read group feeds.
 */
object FacebookGraphClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun saveToken(context: Context, token: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FB_TOKEN, token.trim())
            .apply()
    }

    fun getToken(context: Context): String =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_FB_TOKEN, "")
            .orEmpty()

    fun clearToken(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_FB_TOKEN)
            .apply()
    }

    fun extractGroupId(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        val regex = Regex("facebook\\.com/groups/([^/?#]+)", RegexOption.IGNORE_CASE)
        return regex.find(trimmed)?.groupValues?.getOrNull(1).orEmpty()
    }

    sealed interface FetchResult {
        data class Success(val posts: List<String>) : FetchResult
        data class Error(val message: String) : FetchResult
    }

    suspend fun fetchGroupFeed(groupId: String, accessToken: String, limit: Int = 8): FetchResult =
        withContext(Dispatchers.IO) {
            if (groupId.isBlank()) {
                return@withContext FetchResult.Error("No Facebook group ID found in this link.")
            }
            if (accessToken.isBlank()) {
                return@withContext FetchResult.Error("No Meta Graph API token configured.")
            }
            val safeLimit = limit.coerceIn(1, 25)
            val url = "https://graph.facebook.com/v20.0/$groupId/feed?fields=message,created_time&limit=$safeLimit&access_token=$accessToken"
            val request = Request.Builder().url(url).get().build()
            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val msg = try {
                            JSONObject(body).optJSONObject("error")?.optString("message")
                                ?: "Meta Graph API returned HTTP ${response.code}."
                        } catch (_: Exception) {
                            "Meta Graph API returned HTTP ${response.code}."
                        }
                        return@withContext FetchResult.Error(msg)
                    }
                    val data = JSONObject(body).optJSONArray("data")
                    val posts = buildList {
                        if (data != null) {
                            for (i in 0 until data.length()) {
                                val message = data.optJSONObject(i)?.optString("message").orEmpty().trim()
                                if (message.length >= 15) add(message)
                            }
                        }
                    }
                    if (posts.isEmpty()) {
                        FetchResult.Error("Connected successfully, but no readable text posts were returned for this group.")
                    } else {
                        FetchResult.Success(posts)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Graph API fetch failed: ${e.message}")
                FetchResult.Error(e.localizedMessage ?: "Network error contacting Meta Graph API.")
            }
        }
}
