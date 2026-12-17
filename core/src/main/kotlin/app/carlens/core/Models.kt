package app.carlens.core

/** A rectangle in fractions (0..1) of the captured frame. x and y are the top-left corner. */
data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h
}

/** One vehicle the model found in a frame. */
data class Detection(
    val box: Box,
    val make: String,
    val model: String,
    val trim: String,
    val yearFrom: Int?,
    val yearTo: Int?,
    val price: Int?,
    val priceLow: Int?,
    val priceHigh: Int?,
    val isNew: Boolean,
    val conf: Float,
) {
    val key: String get() = CarKey.of(make, model)
}

/** Identity of a car in the garage: make + model, ignoring case and punctuation. */
object CarKey {
    fun of(make: String, model: String): String = norm(make) + "|" + norm(model)

    private fun norm(s: String): String {
        val sb = StringBuilder()
        var gap = false
        for (ch in s.lowercase()) {
            if (ch.isLetterOrDigit()) {
                if (gap && sb.isNotEmpty()) sb.append('-')
                sb.append(ch)
                gap = false
            } else {
                gap = true
            }
        }
        return sb.toString()
    }
}
