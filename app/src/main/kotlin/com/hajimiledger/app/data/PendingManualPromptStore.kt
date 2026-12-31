package com.hajimiledger.app.data

import android.content.Context
import com.hajimiledger.core.model.TransactionType
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class PendingManualPrompt(
    val id: String,
    val title: String,
    val detail: String,
    val initialType: TransactionType,
    val accountKeyword: String,
    val merchantHint: String = "",
    val noteHint: String = "",
    val createdAtMs: Long
)

/**
 * Lightweight SharedPreferences-backed queue for unrecorded manual-entry prompts
 * (WeChat red-packet/transfer & Alipay amount-less incoming transfer notices).
 * Keeps prompts visible on the Ledger Home screen even if the notification or overlay
 * is swiped away. Auto-expires entries older than 24 hours; zero Room schema changes.
 */
class PendingManualPromptStore(
    context: Context,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() }
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val _promptsFlow = MutableStateFlow<List<PendingManualPrompt>>(emptyList())
    val promptsFlow: StateFlow<List<PendingManualPrompt>> = _promptsFlow.asStateFlow()

    init {
        refresh()
    }

    fun refresh(): List<PendingManualPrompt> = synchronized(lock) {
        val now = clockEpochMs()
        val pruned = loadLocked().filter { now - it.createdAtMs in 0L..TTL_MS }
        saveLocked(pruned)
        _promptsFlow.value = pruned
        pruned
    }

    fun addPrompt(
        title: String,
        detail: String,
        initialType: TransactionType,
        accountKeyword: String,
        merchantHint: String = "",
        noteHint: String = ""
    ): PendingManualPrompt = synchronized(lock) {
        val now = clockEpochMs()
        val existing = loadLocked().filter { now - it.createdAtMs in 0L..TTL_MS }
        val dup = existing.firstOrNull {
            it.title == title &&
                it.initialType == initialType &&
                it.merchantHint == merchantHint &&
                (now - it.createdAtMs) < DEDUP_WINDOW_MS
        }
        if (dup != null) {
            _promptsFlow.value = existing
            return@synchronized dup
        }
        val entry = PendingManualPrompt(
            id = UUID.randomUUID().toString(),
            title = title,
            detail = detail,
            initialType = initialType,
            accountKeyword = accountKeyword,
            merchantHint = merchantHint,
            noteHint = noteHint,
            createdAtMs = now
        )
        val updated = (listOf(entry) + existing).take(MAX_ITEMS)
        saveLocked(updated)
        _promptsFlow.value = updated
        entry
    }

    fun dismiss(id: String) = synchronized(lock) {
        val now = clockEpochMs()
        val updated = loadLocked()
            .filter { it.id != id && now - it.createdAtMs in 0L..TTL_MS }
        saveLocked(updated)
        _promptsFlow.value = updated
    }

    fun clearAll() = synchronized(lock) {
        saveLocked(emptyList())
        _promptsFlow.value = emptyList()
    }

    private fun loadLocked(): List<PendingManualPrompt> {
        val raw = prefs.getString(KEY_PROMPTS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val title = obj.optString("title").takeIf { it.isNotBlank() } ?: continue
                    val detail = obj.optString("detail")
                    val typeName = obj.optString("initialType")
                    val type = TransactionType.entries.firstOrNull { it.name == typeName }
                        ?: TransactionType.EXPENSE
                    val createdAt = obj.optLong("createdAtMs", 0L)
                    if (createdAt <= 0L) continue
                    add(
                        PendingManualPrompt(
                            id = id,
                            title = title,
                            detail = detail,
                            initialType = type,
                            accountKeyword = obj.optString("accountKeyword"),
                            merchantHint = obj.optString("merchantHint"),
                            noteHint = obj.optString("noteHint"),
                            createdAtMs = createdAt
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveLocked(list: List<PendingManualPrompt>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("detail", item.detail)
                    .put("initialType", item.initialType.name)
                    .put("accountKeyword", item.accountKeyword)
                    .put("merchantHint", item.merchantHint)
                    .put("noteHint", item.noteHint)
                    .put("createdAtMs", item.createdAtMs)
            )
        }
        prefs.edit().putString(KEY_PROMPTS_JSON, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "hajimi_pending_manual_prompts"
        private const val KEY_PROMPTS_JSON = "prompts_json"
        const val TTL_MS: Long = 24L * 60L * 60L * 1000L
        const val DEDUP_WINDOW_MS: Long = 20_000L
        private const val MAX_ITEMS = 5
    }
}
