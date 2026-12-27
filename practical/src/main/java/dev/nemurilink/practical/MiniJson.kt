package dev.nemurilink.practical

/**
 * Minimal pure-Kotlin JSON parser/serializer (no Android org.json, so unit
 * tests run on the JVM). Values: Map<String,Any?>, List<Any?>, String,
 * Double, Boolean, null. Numbers that are integral and fit in Long are
 * returned as Long.
 */
object MiniJson {

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipWs()
        val v = p.value()
        p.skipWs()
        require(p.atEnd()) { "trailing characters at ${p.pos}" }
        return v
    }

    fun stringify(value: Any?, indent: Int = 0): String {
        val sb = StringBuilder()
        write(sb, value, indent, 0)
        return sb.toString()
    }

    private fun write(sb: StringBuilder, v: Any?, indent: Int, depth: Int) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(v.toString())
            is Number -> sb.append(
                if (v is Double && v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
            )
            is String -> sb.append('"').append(escape(v)).append('"')
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                var first = true
                for ((k, item) in v) {
                    if (!first) sb.append(',')
                    first = false
                    if (indent > 0) sb.append('\n').append(" ".repeat(indent * (depth + 1)))
                    sb.append('"').append(escape(k.toString())).append("\":")
                    if (indent > 0) sb.append(' ')
                    write(sb, item, indent, depth + 1)
                }
                if (indent > 0) sb.append('\n').append(" ".repeat(indent * depth))
                sb.append('}')
            }
            is List<*> -> {
                if (v.isEmpty()) { sb.append("[]"); return }
                sb.append('[')
                var first = true
                for (item in v) {
                    if (!first) sb.append(',')
                    first = false
                    if (indent > 0) sb.append('\n').append(" ".repeat(indent * (depth + 1)))
                    write(sb, item, indent, depth + 1)
                }
                if (indent > 0) sb.append('\n').append(" ".repeat(indent * depth))
                sb.append(']')
            }
            else -> sb.append('"').append(escape(v.toString())).append('"')
        }
    }

    fun escape(s: String): String = buildString {
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }

    private class Parser(private val s: String) {
        var pos = 0
        fun atEnd() = pos >= s.length
        fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }

        fun value(): Any? {
            require(pos < s.length) { "unexpected end of JSON" }
            return when (s[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> number()
            }
        }

        private fun expect(lit: String) {
            require(s.startsWith(lit, pos)) { "expected $lit at $pos" }
            pos += lit.length
        }

        private fun obj(): Map<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < s.length && s[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                val key = string()
                skipWs()
                require(pos < s.length && s[pos] == ':') { "expected ':' at $pos" }
                pos++
                skipWs()
                map[key] = value()
                skipWs()
                require(pos < s.length) { "unterminated object" }
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> throw IllegalArgumentException("expected ',' or '}' at $pos")
                }
            }
        }

        private fun arr(): List<Any?> {
            pos++ // [
            val list = mutableListOf<Any?>()
            skipWs()
            if (pos < s.length && s[pos] == ']') { pos++; return list }
            while (true) {
                skipWs()
                list += value()
                skipWs()
                require(pos < s.length) { "unterminated array" }
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> throw IllegalArgumentException("expected ',' or ']' at $pos")
                }
            }
        }

        private fun string(): String {
            require(pos < s.length && s[pos] == '"') { "expected string at $pos" }
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        require(pos < s.length) { "unterminated escape" }
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('')
                            'u' -> {
                                require(pos + 4 <= s.length) { "bad \\u escape" }
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("bad escape \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("unterminated string")
        }

        private fun number(): Any {
            val start = pos
            if (pos < s.length && s[pos] == '-') pos++
            while (pos < s.length && (s[pos].isDigit() || s[pos] in ".eE+-")) pos++
            val text = s.substring(start, pos)
            require(text.isNotEmpty()) { "bad value at $start" }
            return text.toLongOrNull() ?: text.toDoubleOrNull()
                ?: throw IllegalArgumentException("bad number '$text'")
        }
    }
}

// Typed accessors over MiniJson values.
@Suppress("UNCHECKED_CAST")
fun Any?.asMap(): Map<String, Any?> = this as? Map<String, Any?> ?: emptyMap()
fun Any?.asList(): List<Any?> = this as? List<*> ?: emptyList()
fun Any?.asLongOrNull(): Long? = (this as? Number)?.toLong()
fun Any?.asIntOrNull(): Int? = (this as? Number)?.toInt()
fun Any?.asStringOrNull(): String? = this as? String
