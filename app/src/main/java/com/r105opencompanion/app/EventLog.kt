package com.r105opencompanion.app

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * In-memory ring-buffer event log mirrored to logcat (tag "R105Companion").
 * Never log Wi-Fi passphrases or sensitive device identifiers.
 */
object EventLog {
    private const val TAG = "R105Companion"
    private const val MAX_LINES = 300
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    fun log(message: String) {
        runCatching { Log.i(TAG, message) }
        val line = "${LocalDateTime.now().format(timeFmt)} $message"
        synchronized(_lines) {
            val next = _lines.value + line
            _lines.value = if (next.size > MAX_LINES) next.takeLast(MAX_LINES) else next
        }
    }

    fun clear() {
        synchronized(_lines) { _lines.value = emptyList() }
    }

    fun exportJson(extra: JSONObject = JSONObject()): String =
        JSONObject().apply {
            put("app", "R105-OpenCompanion")
            put("events", JSONArray(_lines.value))
            extra.keys().forEach { key -> put(key, extra.get(key)) }
        }.toString(2)
}
