package app.carlens.core

data class GarageEntry(
    val key: String,
    val make: String,
    val model: String,
    val trim: String,
    val yearFrom: Int?,
    val yearTo: Int?,
    val price: Int?,
    val priceLow: Int?,
    val priceHigh: Int?,
    val bestConf: Float,
    /** Separate sightings: the same car seen again within [GarageBook.ENCOUNTER_GAP_MS] counts once. */
    val seen: Int,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val thumb: String?,
)

enum class Status { NEW, KNOWN, UNSURE }

class Outcome(
    val detection: Detection,
    val status: Status,
    /** True when the caller should (re)write this car's thumbnail from the frame it was found in. */
    val needsThumb: Boolean,
) {
    val key: String get() = detection.key
}

class GarageBook(initial: List<GarageEntry> = emptyList()) {
    private val map = LinkedHashMap<String, GarageEntry>()

    init {
        for (e in initial) map[e.key] = e
    }

    /** Most recently seen first. */
    val entries: List<GarageEntry> get() = map.values.sortedByDescending { it.lastSeenMs }
    val size: Int get() = map.size

    fun get(key: String): GarageEntry? = map[key]

    /**
     * Records everything found in one scanned frame. Duplicates of the same make+model in one frame
     * collapse to the most confident one. Cars under [MIN_CONF] are reported UNSURE and not stored.
     */
    fun recordScan(found: List<Detection>, nowMs: Long): List<Outcome> {
        val best = LinkedHashMap<String, Detection>()
        for (d in found) {
            val cur = best[d.key]
            if (cur == null || d.conf > cur.conf) best[d.key] = d
        }
        val out = ArrayList<Outcome>()
        for ((key, d) in best) {
            if (d.conf < MIN_CONF) {
                out.add(Outcome(d, Status.UNSURE, false))
                continue
            }
            val old = map[key]
            if (old == null) {
                map[key] = GarageEntry(
                    key, d.make, d.model, d.trim, d.yearFrom, d.yearTo, d.price, d.priceLow, d.priceHigh,
                    d.conf, 1, nowMs, nowMs, null,
                )
                out.add(Outcome(d, Status.NEW, true))
            } else {
                val encounter = nowMs - old.lastSeenMs >= ENCOUNTER_GAP_MS
                val better = d.conf > old.bestConf + 0.05f
                var e = old.copy(seen = if (encounter) old.seen + 1 else old.seen, lastSeenMs = nowMs)
                if (better) {
                    e = e.copy(
                        make = d.make, model = d.model, trim = d.trim,
                        yearFrom = d.yearFrom, yearTo = d.yearTo,
                        price = d.price, priceLow = d.priceLow, priceHigh = d.priceHigh,
                        bestConf = d.conf,
                    )
                }
                map[key] = e
                out.add(Outcome(d, Status.KNOWN, better || old.thumb == null))
            }
        }
        return out
    }

    fun setThumb(key: String, name: String) {
        val e = map[key] ?: return
        map[key] = e.copy(thumb = name)
    }

    fun remove(key: String): GarageEntry? = map.remove(key)

    fun toJsonString(): String {
        val list = map.values.map { e ->
            linkedMapOf<String, Any?>(
                "key" to e.key, "make" to e.make, "model" to e.model, "trim" to e.trim,
                "yearFrom" to e.yearFrom, "yearTo" to e.yearTo,
                "price" to e.price, "priceLow" to e.priceLow, "priceHigh" to e.priceHigh,
                "bestConf" to e.bestConf, "seen" to e.seen,
                "firstSeenMs" to e.firstSeenMs, "lastSeenMs" to e.lastSeenMs, "thumb" to e.thumb,
            )
        }
        return MiniJson.stringify(linkedMapOf<String, Any?>("version" to 1, "cars" to list))
    }

    companion object {
        const val MIN_CONF = 0.5f
        const val ENCOUNTER_GAP_MS = 20_000L

        fun thumbName(key: String): String =
            key.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("") + ".jpg"

        /** Reads what [toJsonString] wrote. Anything unreadable gives an empty book rather than an error. */
        fun fromJsonString(text: String): GarageBook {
            val root = try {
                J.obj(MiniJson.parse(text))
            } catch (e: JsonException) {
                null
            } ?: return GarageBook()
            val items = J.list(root["cars"]) ?: return GarageBook()
            val entries = ArrayList<GarageEntry>()
            for (item in items) {
                val o = J.obj(item) ?: continue
                val key = J.str(o, "key")
                val make = J.str(o, "make")
                val model = J.str(o, "model")
                if (key.isEmpty() || make.isEmpty() || model.isEmpty()) continue
                entries.add(
                    GarageEntry(
                        key = key, make = make, model = model, trim = J.str(o, "trim"),
                        yearFrom = J.dbl(o["yearFrom"])?.toInt(), yearTo = J.dbl(o["yearTo"])?.toInt(),
                        price = J.dbl(o["price"])?.toInt(), priceLow = J.dbl(o["priceLow"])?.toInt(),
                        priceHigh = J.dbl(o["priceHigh"])?.toInt(),
                        bestConf = (J.dbl(o["bestConf"]) ?: 0.5).toFloat(),
                        seen = (J.dbl(o["seen"]) ?: 1.0).toInt().coerceAtLeast(1),
                        firstSeenMs = (J.dbl(o["firstSeenMs"]) ?: 0.0).toLong(),
                        lastSeenMs = (J.dbl(o["lastSeenMs"]) ?: 0.0).toLong(),
                        thumb = J.str(o, "thumb").ifEmpty { null },
                    ),
                )
            }
            return GarageBook(entries)
        }
    }
}
