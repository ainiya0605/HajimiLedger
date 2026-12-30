package com.hajimiledger.app.data

import org.json.JSONArray
import org.json.JSONException

/**
 * Lightweight, zero-dependency JSON string-array codec backed by Android's built-in org.json.
 */
object KeywordJsonCodec {
    fun encode(keywords: List<String>): String {
        val array = JSONArray()
        keywords
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .forEach { array.put(it) }
        return array.toString()
    }

    fun decode(rawJson: String): List<String> {
        if (rawJson.isBlank()) return emptyList()
        return try {
            val array = JSONArray(rawJson)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val value = array.optString(i, "").trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }
}
