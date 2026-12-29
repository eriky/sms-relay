package dev.thedutch.smsrelay

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

data class Chat(
    val key: String,
    val name: String,
    val source: String,
    val group: Boolean,
    val allowed: Boolean,
    val lastTime: Long,
    val lastText: String,
    /** True for an app as a whole, false for one conversation inside a messaging app. */
    val app: Boolean = false,
    /** Notifications that contain one of these texts are not forwarded. */
    val filters: List<String> = emptyList(),
)

data class LogEntry(
    val id: Long,
    val at: Long,
    val source: String,
    val chat: String,
    val sender: String,
    val text: String,
    val outcome: Outcome,
    val detail: String,
    /** The whitelist entry this came from, or empty when there is none (a missed call). */
    val key: String = "",
)

/** Everything the app remembers, kept in one SharedPreferences file. */
class Store private constructor(context: Context) {
    val prefs: SharedPreferences =
        context.getSharedPreferences("forwarder", Context.MODE_PRIVATE)

    var number: String
        get() = prefs.getString("number", "") ?: ""
        set(value) = prefs.edit().putString("number", value.trim()).apply()

    var dailyLimit: Int
        get() = prefs.getInt("limit", DEFAULT_LIMIT)
        set(value) = prefs.edit().putInt("limit", value.coerceAtLeast(0)).apply()

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    /** Whether missed calls are forwarded, and the time of the last one already handled. */
    var missedCalls: Boolean
        get() = prefs.getBoolean("missed_calls", false)
        set(value) = prefs.edit().putBoolean("missed_calls", value).apply()

    var callsSeenUntil: Long
        get() = prefs.getLong("calls_seen_until", 0)
        set(value) = prefs.edit().putLong("calls_seen_until", value).apply()

    /** "system", "light" or "dark". */
    var theme: String
        get() = prefs.getString("theme", THEME_SYSTEM) ?: THEME_SYSTEM
        set(value) {
            // Written at once: the screen is rebuilt right after and reads it back.
            prefs.edit().putString("theme", value).commit()
        }

    // --- the area that switches forwarding on ---

    /** The area's center as latitude and longitude, or null when none is set. */
    fun area(): Pair<Double, Double>? {
        val lat = prefs.getString("area_lat", null)?.toDoubleOrNull() ?: return null
        val lng = prefs.getString("area_lng", null)?.toDoubleOrNull() ?: return null
        return lat to lng
    }

    fun setArea(latitude: Double, longitude: Double) {
        prefs.edit().putString("area_lat", latitude.toString()).putString("area_lng", longitude.toString()).apply()
    }

    fun clearArea() {
        prefs.edit().remove("area_lat").remove("area_lng").remove("area_inside").remove("area_auto")
            .remove("area_background").apply()
    }

    var areaRadius: Int
        get() = prefs.getInt("area_radius", 500)
        set(value) = prefs.edit().putInt("area_radius", value).apply()

    var areaInside: Boolean
        get() = prefs.getBoolean("area_inside", false)
        set(value) = prefs.edit().putBoolean("area_inside", value).apply()

    /** Whether the alert was registered with permission to work in the background. */
    var areaBackground: Boolean
        get() = prefs.getBoolean("area_background", false)
        set(value) = prefs.edit().putBoolean("area_background", value).apply()

    /** Whether arriving sends a summary, and the last log entry an earlier one covered. */
    var arrivalSummary: Boolean
        get() = prefs.getBoolean("arrival_summary", false)
        set(value) = prefs.edit().putBoolean("arrival_summary", value).apply()

    var summarySeenUntil: Long
        get() = prefs.getLong("summary_seen_until", 0)
        set(value) = prefs.edit().putLong("summary_seen_until", value).apply()

    // --- daily counter ---

    @Synchronized
    fun sentToday(): Int =
        if (prefs.getString("count_day", "") == today()) prefs.getInt("count", 0) else 0

    /** Counts one SMS about to be sent, and returns the day it was counted on. */
    @Synchronized
    fun countSms(): String {
        val day = today()
        prefs.edit().putString("count_day", day).putInt("count", sentToday() + 1).apply()
        return day
    }

    /** Takes back an SMS that failed, unless the count has started a new day since. */
    @Synchronized
    fun uncountSms(day: String) {
        val sent = sentToday()
        if (day != today() || sent == 0) return
        prefs.edit().putInt("count", sent - 1).apply()
    }

    @Synchronized
    fun resetCount() {
        prefs.edit().putString("count_day", today()).putInt("count", 0).remove("limit_notice").apply()
    }

    /**
     * Whether the receiver was told that the limit is reached: once a day, and again after the
     * limit was changed or the count was reset.
     */
    var limitNoticeGiven: Boolean
        @Synchronized get() = prefs.getString("limit_notice", "") == "${today()} $dailyLimit"
        @Synchronized set(value) {
            prefs.edit().putString("limit_notice", if (value) "${today()} $dailyLimit" else "").apply()
        }

    private fun today(): String = LocalDate.now().toString()

    // --- chats seen so far ---

    @Synchronized
    fun chats(): List<Chat> {
        val all = JSONObject(prefs.getString("chats", "{}") ?: "{}")
        return all.keys().asSequence().map { key ->
            val o = all.getJSONObject(key)
            Chat(
                key = key,
                name = o.optString("name"),
                source = o.optString("source"),
                group = o.optBoolean("group"),
                allowed = o.optBoolean("allowed"),
                lastTime = o.optLong("lastTime"),
                lastText = o.optString("lastText"),
                app = o.optBoolean("app"),
                filters = o.optJSONArray("filters")
                    ?.let { f -> (0 until f.length()).map { f.optString(it) } }.orEmpty(),
            )
        }.sortedByDescending { it.lastTime }.toList()
    }

    @Synchronized
    fun chat(key: String): Chat? = chats().firstOrNull { it.key == key }

    @Synchronized
    fun saveChat(chat: Chat) {
        val all = JSONObject(prefs.getString("chats", "{}") ?: "{}")
        all.put(
            chat.key,
            JSONObject()
                .put("name", chat.name)
                .put("source", chat.source)
                .put("group", chat.group)
                .put("allowed", chat.allowed)
                .put("lastTime", chat.lastTime)
                .put("lastText", chat.lastText)
                .put("app", chat.app)
                .put("filters", JSONArray(chat.filters)),
        )
        prefs.edit().putString("chats", all.toString()).apply()
    }

    @Synchronized
    fun setAllowed(key: String, allowed: Boolean) {
        chat(key)?.let { saveChat(it.copy(allowed = allowed)) }
    }

    @Synchronized
    fun addFilter(key: String, filter: String) {
        val text = filter.trim()
        val chat = chat(key) ?: return
        if (text.isEmpty() || chat.filters.any { it.equals(text, ignoreCase = true) }) return
        saveChat(chat.copy(filters = chat.filters + text))
    }

    @Synchronized
    fun removeFilter(key: String, filter: String) {
        chat(key)?.let { saveChat(it.copy(filters = it.filters - filter)) }
    }

    @Synchronized
    fun forgetChats() {
        prefs.edit().remove("chats").apply()
    }

    // --- chats added by name, waiting for their first message ---

    @Synchronized
    fun expected(): List<String> {
        val arr = JSONArray(prefs.getString("expected", "[]") ?: "[]")
        return (0 until arr.length()).map { arr.optString(it) }
    }

    @Synchronized
    fun addExpected(name: String) {
        val text = name.trim()
        if (text.isEmpty() || expected().any { Rules.sameName(it, text) }) return
        saveExpected(expected() + text)
    }

    @Synchronized
    fun removeExpected(name: String) {
        saveExpected(expected() - name)
    }

    /** Whether a chat with this name was being waited for. If so, the wait is over. */
    @Synchronized
    fun takeExpected(chatName: String): Boolean {
        val all = expected()
        val rest = all.filterNot { Rules.sameName(it, chatName) }
        if (rest.size == all.size) return false
        saveExpected(rest)
        return true
    }

    private fun saveExpected(names: List<String>) {
        prefs.edit().putString("expected", JSONArray(names).toString()).apply()
    }

    // --- hidden apps: package name to the app's name ---

    @Synchronized
    fun hidden(): Map<String, String> {
        val all = JSONObject(prefs.getString("hidden", "{}") ?: "{}")
        return all.keys().asSequence().associateWith { all.optString(it) }
    }

    @Synchronized
    fun hideApp(pkg: String, name: String) {
        val all = JSONObject(prefs.getString("hidden", "{}") ?: "{}").put(pkg, name)
        prefs.edit().putString("hidden", all.toString()).apply()
    }

    @Synchronized
    fun showApp(pkg: String) {
        val all = JSONObject(prefs.getString("hidden", "{}") ?: "{}")
        all.remove(pkg)
        prefs.edit().putString("hidden", all.toString()).apply()
    }

    // --- log of recent messages, newest first ---

    @Synchronized
    fun log(): List<LogEntry> {
        val arr = JSONArray(prefs.getString("log", "[]") ?: "[]")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            LogEntry(
                id = o.optLong("id"),
                at = o.optLong("at"),
                source = o.optString("source"),
                chat = o.optString("chat"),
                sender = o.optString("sender"),
                text = o.optString("text"),
                outcome = runCatching { Outcome.valueOf(o.optString("outcome")) }
                    .getOrDefault(Outcome.FAILED),
                detail = o.optString("detail"),
                key = o.optString("key"),
            )
        }
    }

    @Synchronized
    fun addLog(entry: LogEntry) {
        saveLog((listOf(entry) + log()).take(MAX_LOG))
    }

    @Synchronized
    fun setOutcome(id: Long, outcome: Outcome, detail: String = "") {
        saveLog(log().map { if (it.id == id) it.copy(outcome = outcome, detail = detail) else it })
    }

    @Synchronized
    fun clearLog() {
        prefs.edit().remove("log").apply()
    }

    @Synchronized
    fun nextId(): Long {
        val id = prefs.getLong("next_id", 1)
        prefs.edit().putLong("next_id", id + 1).apply()
        return id
    }

    /** The id of the newest log entry so far. */
    @Synchronized
    fun lastId(): Long = prefs.getLong("next_id", 1) - 1

    private fun saveLog(entries: List<LogEntry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("at", e.at)
                    .put("source", e.source)
                    .put("chat", e.chat)
                    .put("sender", e.sender)
                    .put("text", e.text)
                    .put("outcome", e.outcome.name)
                    .put("detail", e.detail)
                    .put("key", e.key),
            )
        }
        prefs.edit().putString("log", arr.toString()).apply()
    }

    companion object {
        const val DEFAULT_LIMIT = 5
        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        private const val MAX_LOG = 200

        @Volatile
        private var instance: Store? = null

        fun get(context: Context): Store =
            instance ?: synchronized(this) {
                instance ?: Store(context.applicationContext).also { instance = it }
            }
    }
}
