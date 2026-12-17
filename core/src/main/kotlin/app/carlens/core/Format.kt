package app.carlens.core

object Fmt {
    /** 17500 -> "$17.5k", 250000 -> "$250k", 2900000 -> "$2.9M". */
    fun money(n: Int?): String {
        if (n == null || n <= 0) return ""
        return when {
            n < 1_000 -> "$$n"
            n < 100_000 -> "$" + trimZero(Math.round(n / 100.0) / 10.0) + "k"
            n < 1_000_000 -> "$" + Math.round(n / 1000.0) + "k"
            else -> "$" + trimZero(Math.round(n / 100_000.0) / 10.0) + "M"
        }
    }

    fun range(lo: Int?, hi: Int?): String {
        if (lo == null || hi == null) return ""
        return money(lo) + "\u2013" + money(hi)
    }

    /** 2019,2021 -> "2019\u201321"; 2019,2019 -> "2019". */
    fun years(from: Int?, to: Int?): String {
        if (from == null && to == null) return ""
        if (from == null) return to.toString()
        if (to == null || to == from) return from.toString()
        return if (from / 100 == to / 100) "$from\u2013${(to % 100).toString().padStart(2, '0')}" else "$from\u2013$to"
    }

    fun title(make: String, model: String, trim: String): String =
        listOf(make, model, trim).filter { it.isNotBlank() }.joinToString(" ")

    fun title(d: Detection): String = title(d.make, d.model, d.trim)

    /** Second line of a tag: "2019\u201321 \u00b7 ~$17.5k". */
    fun subtitle(yearFrom: Int?, yearTo: Int?, price: Int?, isNew: Boolean = false): String {
        val parts = ArrayList<String>()
        val y = years(yearFrom, yearTo)
        if (y.isNotEmpty()) parts.add(y)
        val p = money(price)
        if (p.isNotEmpty()) parts.add((if (isNew) "new " else "~") + p)
        return parts.joinToString(" \u00b7 ")
    }

    fun subtitle(d: Detection): String = subtitle(d.yearFrom, d.yearTo, d.price, d.isNew)

    private fun trimZero(v: Double): String {
        val s = v.toString()
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }
}
