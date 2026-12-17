package app.carlens.core

class JsonException(message: String) : Exception(message)

/**
 * Tiny dependency-free JSON reader/writer.
 *
 * Parsed values are: Map<String, Any?> (objects), List<Any?> (arrays), String,
 * Double (every number), Boolean and null. It exists so the core module has no
 * dependencies and behaves identically in unit tests and on the phone.
 */
object MiniJson {
    fun parse(text: String): Any? {
        val p = Reader(text)
        p.skipWs()
        val v = p.value(0)
        p.skipWs()
        if (p.i != text.length) throw JsonException("Trailing data at ${p.i}")
        return v
    }

    fun stringify(v: Any?): String {
        val sb = StringBuilder()
        write(sb, v)
        return sb.toString()
    }

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean -> sb.append(if (v) "true" else "false")
            is Int -> sb.append(v)
            is Long -> sb.append(v)
            is Float -> writeDouble(sb, v.toDouble())
            is Double -> writeDouble(sb, v)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(',')
                    first = false
                    quote(sb, k.toString())
                    sb.append(':')
                    write(sb, x)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, x)
                }
                sb.append(']')
            }
            else -> quote(sb, v.toString())
        }
    }

    private fun writeDouble(sb: StringBuilder, d: Double) {
        when {
            d.isNaN() || d.isInfinite() -> sb.append("null")
            d == Math.rint(d) && Math.abs(d) < 1e15 -> sb.append(d.toLong())
            else -> sb.append(d.toString())
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') {
                    sb.append("\\u")
                    sb.append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private class Reader(val s: String) {
        var i = 0

        fun skipWs() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        fun value(depth: Int): Any? {
            if (depth > 64) throw JsonException("Nesting too deep")
            if (i >= s.length) throw JsonException("Unexpected end of text")
            val c = s[i]
            return when {
                c == '{' -> obj(depth)
                c == '[' -> arr(depth)
                c == '"' -> str()
                c == 't' -> lit("true", true)
                c == 'f' -> lit("false", false)
                c == 'n' -> lit("null", null)
                c == '-' || (c in '0'..'9') -> num()
                else -> throw JsonException("Unexpected '$c' at $i")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) throw JsonException("Bad literal at $i")
            i += word.length
            return v
        }

        private fun expect(c: Char) {
            if (i < s.length && s[i] == c) i++ else throw JsonException("Expected '$c' at $i")
        }

        private fun obj(depth: Int): Map<String, Any?> {
            i++ // {
            val m = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < s.length && s[i] == '}') {
                i++
                return m
            }
            while (true) {
                skipWs()
                if (i >= s.length || s[i] != '"') throw JsonException("Expected a key at $i")
                val k = str()
                skipWs()
                expect(':')
                skipWs()
                m[k] = value(depth + 1)
                skipWs()
                if (i >= s.length) throw JsonException("Unterminated object")
                if (s[i] == ',') {
                    i++
                } else if (s[i] == '}') {
                    i++
                    return m
                } else {
                    throw JsonException("Expected ',' or '}' at $i")
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            i++ // [
            val l = ArrayList<Any?>()
            skipWs()
            if (i < s.length && s[i] == ']') {
                i++
                return l
            }
            while (true) {
                skipWs()
                l.add(value(depth + 1))
                skipWs()
                if (i >= s.length) throw JsonException("Unterminated array")
                if (s[i] == ',') {
                    i++
                } else if (s[i] == ']') {
                    i++
                    return l
                } else {
                    throw JsonException("Expected ',' or ']' at $i")
                }
            }
        }

        private fun str(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw JsonException("Unterminated string")
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c != '\\') {
                    sb.append(c)
                    continue
                }
                if (i >= s.length) throw JsonException("Bad escape")
                when (val e = s[i++]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000c')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (i + 4 > s.length) throw JsonException("Bad \\u escape")
                        val code = s.substring(i, i + 4).toIntOrNull(16) ?: throw JsonException("Bad \\u escape")
                        sb.append(code.toChar())
                        i += 4
                    }
                    else -> throw JsonException("Bad escape '\\$e'")
                }
            }
        }

        private fun num(): Double {
            val start = i
            while (i < s.length && (s[i] in '0'..'9' || s[i] == '-' || s[i] == '+' || s[i] == '.' || s[i] == 'e' || s[i] == 'E')) i++
            return s.substring(start, i).toDoubleOrNull() ?: throw JsonException("Bad number at $start")
        }
    }
}

/** Small typed readers over parsed JSON, tolerant of the model's loose output. */
object J {
    @Suppress("UNCHECKED_CAST")
    fun obj(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun list(v: Any?): List<Any?>? = v as? List<Any?>

    fun str(m: Map<String, Any?>, key: String): String {
        val v = m[key]
        return when (v) {
            is String -> v.trim()
            is Double -> if (v == Math.rint(v)) v.toLong().toString() else v.toString()
            else -> ""
        }
    }

    /** A number, or a string such as "$17,500" reduced to its digits. */
    fun dbl(v: Any?): Double? {
        val d = when (v) {
            is Double -> v
            is String -> v.filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull()
            else -> null
        }
        return if (d != null && !d.isNaN() && !d.isInfinite()) d else null
    }

    fun bool(v: Any?): Boolean = when (v) {
        is Boolean -> v
        is String -> v.trim().equals("true", ignoreCase = true)
        else -> false
    }
}
