package com.moj.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Optional online answers through OpenRouter. The key stays in this phone's private storage. */
object AiClient {
    private fun prefs(context: Context) = context.getSharedPreferences("ai", Context.MODE_PRIVATE)

    fun key(context: Context): String = prefs(context).getString("key", "") ?: ""

    fun save(context: Context, key: String) {
        prefs(context).edit().putString("key", key.trim()).apply()
    }

    fun ask(key: String, question: String): String {
        return try {
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", "تو دستیار صوتی Baby AI هستی. خیلی کوتاه و ساده و فقط به فارسی جواب بده."))
                .put(JSONObject().put("role", "user").put("content", question))
            val body = JSONObject().put("model", "openrouter/free").put("messages", messages)
            val connection = URL("https://openrouter.ai/api/v1/chat/completions").openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = 15000
                connection.readTimeout = 45000
                connection.doOutput = true
                connection.setRequestProperty("Authorization", "Bearer $key")
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                when (val code = connection.responseCode) {
                    200 -> {
                        val text = connection.inputStream.bufferedReader().use { it.readText() }
                        JSONObject(text).getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("message").optString("content").trim()
                            .ifBlank { "جوابی نیامد، دوباره بپرس" }
                    }
                    401 -> "کلید درست نیست"
                    429 -> "سهم رایگان فعلاً تمام شده"
                    else -> "سرویس جواب نداد، خطای $code"
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            "به اینترنت وصل نشدم"
        }
    }
}
