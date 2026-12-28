package com.mobilerun.portal.customprovider

import org.json.JSONObject

/**
 * 1.1.3-fix: turns a brain reply into actions. Accepts {"t","a":[...]} (1.1.3), {"thought","action":{}}
 * (old) or a bare action. When the reply was cut off (max_tokens / "reached the length limit") or
 * has extra text around it, [parse] salvages every COMPLETE action object it can find instead of
 * throwing the whole step away. Pure (org.json only), so it is easy to test.
 */
object ReplyParser {
    data class Parsed(val thought: String, val actions: List<JSONObject>, val salvaged: Boolean)

    private const val MAX_ACTIONS = 5
    private val ARRAY_KEY = Regex("\"(a|actions)\"\\s*:\\s*\\[")
    private val SINGLE_KEY = Regex("\"(a|action)\"\\s*:\\s*\\{")
    private val THOUGHT = Regex("\"(t|thought)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)")

    fun parse(reply: String): Parsed? = full(reply) ?: salvage(reply)

    private fun clean(reply: String): String =
        reply.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

    /** The whole reply (or its first balanced object) is valid JSON. */
    fun full(reply: String): Parsed? {
        val text = clean(reply)
        val start = text.indexOf('{')
        if (start < 0) return null
        val candidates = ArrayList<String>()
        balancedAt(text, start)?.let { candidates.add(it) }
        val end = text.lastIndexOf('}')
        if (end > start) candidates.add(text.substring(start, end + 1))
        for (c in candidates) {
            val obj = runCatching { JSONObject(c) }.getOrNull() ?: continue
            fromObject(obj)?.let { return it }
        }
        return null
    }

    private fun fromObject(obj: JSONObject): Parsed? {
        val thought = obj.optString("t", obj.optString("thought", ""))
        val list = mutableListOf<JSONObject>()
        val arr = obj.optJSONArray("a") ?: obj.optJSONArray("actions")
        if (arr != null) {
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
        } else {
            val single = obj.optJSONObject("a") ?: obj.optJSONObject("action")
                ?: if (obj.has("type")) obj else null
            if (single != null) list.add(single)
        }
        return if (list.isEmpty()) null else Parsed(thought, list, salvaged = false)
    }

    /** Cut-off reply: keep each complete action object, drop the unfinished tail. */
    fun salvage(reply: String): Parsed? {
        val text = clean(reply)
        val thought = THOUGHT.find(text)?.groupValues?.get(2)?.replace("\\\"", "\"").orEmpty()
        val actions = mutableListOf<JSONObject>()

        val arrayMatch = ARRAY_KEY.find(text)
        if (arrayMatch != null) {
            var pos = arrayMatch.range.last + 1
            while (pos < text.length && actions.size < MAX_ACTIONS) {
                while (pos < text.length && (text[pos].isWhitespace() || text[pos] == ',')) pos++
                if (pos >= text.length || text[pos] != '{') break
                val obj = balancedAt(text, pos) ?: break // unfinished object: stop here
                runCatching { JSONObject(obj) }.getOrNull()?.takeIf { it.has("type") }?.let { actions.add(it) }
                pos += obj.length
            }
        }
        if (actions.isEmpty()) {
            SINGLE_KEY.find(text)?.let { m ->
                val at = m.range.last
                balancedAt(text, at)?.let { o ->
                    runCatching { JSONObject(o) }.getOrNull()?.takeIf { it.has("type") }?.let { actions.add(it) }
                }
            }
        }
        if (actions.isEmpty()) {
            // Last resort: any complete {"type":...} object anywhere in the text.
            var i = text.indexOf('{')
            while (i >= 0 && actions.size < MAX_ACTIONS) {
                val o = balancedAt(text, i)
                val obj = o?.let { runCatching { JSONObject(it) }.getOrNull() }
                if (obj != null && obj.has("type") && obj.optJSONArray("a") == null) {
                    actions.add(obj)
                    i = text.indexOf('{', i + o!!.length)
                } else {
                    i = text.indexOf('{', i + 1)
                }
            }
        }
        return if (actions.isEmpty()) null else Parsed(thought, actions, salvaged = true)
    }

    /** The balanced {...} starting at [start] (strings and escapes respected), or null if it never closes. */
    fun balancedAt(text: String, start: Int): String? {
        if (start < 0 || start >= text.length || text[start] != '{') return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                if (escape) escape = false
                else if (c == '\\') escape = true
                else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                    if (depth < 0) return null
                }
            }
        }
        return null
    }
}
