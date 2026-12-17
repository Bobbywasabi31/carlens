package app.carlens.core

class CarParseException(message: String) : Exception(message)

object CarParser {
    /** Turns the model's text reply into detections. Throws [CarParseException] if there is no usable JSON. */
    fun parse(text: String): List<Detection> {
        val root = extractJson(text) ?: throw CarParseException("The reply had no JSON in it")
        val rootObj = J.obj(root)
        val arr: List<Any?> = when {
            root is List<*> -> root
            rootObj != null -> J.list(rootObj["cars"]) ?: throw CarParseException("The reply had no \"cars\" list")
            else -> throw CarParseException("Unexpected reply shape")
        }
        val out = ArrayList<Detection>()
        for (item in arr) {
            val o = J.obj(item) ?: continue
            clean(o)?.let { out.add(it) }
        }
        return out
    }

    internal fun extractJson(text: String): Any? {
        val s = text.trim()
        // Whichever bracket opens first is the outer one; try it first, then the other.
        val tries = listOf('{' to '}', '[' to ']').sortedBy { (open, _) ->
            val at = s.indexOf(open)
            if (at < 0) Int.MAX_VALUE else at
        }
        for ((open, close) in tries) {
            val a = s.indexOf(open)
            val b = s.lastIndexOf(close)
            if (a < 0 || b <= a) continue
            try {
                return MiniJson.parse(s.substring(a, b + 1))
            } catch (e: JsonException) {
                // try the next bracket style
            }
        }
        return null
    }

    internal fun clean(o: Map<String, Any?>): Detection? {
        val boxList = J.list(o["box"]) ?: return null
        if (boxList.size < 4) return null
        val nums = boxList.take(4).map { J.dbl(it) ?: return null }
        var x = nums[0]
        var y = nums[1]
        var w = nums[2]
        var h = nums[3]

        // The prompt asks for fractions; tolerate percentages or per-mille.
        val far = maxOf(x + w, y + h)
        if (far > 1.5) {
            val d = if (far > 100) 1000.0 else 100.0
            x /= d; y /= d; w /= d; h /= d
        }
        x = x.coerceIn(0.0, 0.98)
        y = y.coerceIn(0.0, 0.98)
        w = minOf(maxOf(w, 0.03), 1.0 - x)
        h = minOf(maxOf(h, 0.03), 1.0 - y)

        val make = J.str(o, "make").take(40)
        val model = J.str(o, "model").take(40)
        if (make.isEmpty() || model.isEmpty()) return null

        var yf = year(o["year_from"])
        var yt = year(o["year_to"])
        if (yf != null && yt != null && yf > yt) {
            val t = yf; yf = yt; yt = t
        }
        var lo = money(o["price_low"])
        var hi = money(o["price_high"])
        if (lo != null && hi != null && lo > hi) {
            val t = lo; lo = hi; hi = t
        }
        var price = money(o["price"])
        if (price == null && lo != null && hi != null) price = (lo + hi) / 2

        val conf = (J.dbl(o["conf"]) ?: 0.5).coerceIn(0.0, 1.0)
        return Detection(
            box = Box(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat()),
            make = make,
            model = model,
            trim = J.str(o, "trim").take(40),
            yearFrom = yf,
            yearTo = yt,
            price = price,
            priceLow = lo,
            priceHigh = hi,
            isNew = J.bool(o["new"]),
            conf = conf.toFloat(),
        )
    }

    private fun year(v: Any?): Int? {
        val d = J.dbl(v) ?: return null
        val n = d.toInt()
        return if (n in 1900..2100) n else null
    }

    private fun money(v: Any?): Int? {
        val d = J.dbl(v) ?: return null
        return if (d > 0 && d < 1e9) Math.round(d).toInt() else null
    }
}
