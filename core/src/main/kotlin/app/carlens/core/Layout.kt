package app.carlens.core

data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun intersects(o: Rect): Boolean =
        left < o.right && o.left < right && top < o.bottom && o.top < bottom
}

data class TagSize(val w: Float, val h: Float)

data class IntRect(val x: Int, val y: Int, val w: Int, val h: Int)

object TagLayout {
    /**
     * Places one price tag per detection, in pixels. A tag sits just above its car (or inside the
     * top edge when there is no room above), stays inside the view, and is nudged up or down to
     * avoid overlapping tags that were already placed.
     */
    fun place(
        boxes: List<Box>,
        sizes: List<TagSize>,
        viewW: Float,
        viewH: Float,
        margin: Float = 8f,
        gap: Float = 6f,
    ): List<Rect> {
        val placed = ArrayList<Rect>()
        for (i in boxes.indices) {
            val b = boxes[i]
            val s = sizes[i]
            val bx = b.x * viewW
            val by = b.y * viewH
            var top = by - s.h - gap
            if (top < margin) top = by + gap
            val left = bx.coerceIn(margin, maxOf(margin, viewW - s.w - margin))
            val maxTop = maxOf(margin, viewH - s.h - margin)
            top = top.coerceIn(margin, maxTop)

            val step = s.h + gap
            val candidates = listOf(0f, step, -step, 2 * step, -2 * step, 3 * step, -3 * step)
            var chosen: Rect? = null
            for (dy in candidates) {
                val t = (top + dy).coerceIn(margin, maxTop)
                val r = Rect(left, t, left + s.w, t + s.h)
                if (placed.none { it.intersects(r) }) {
                    chosen = r
                    break
                }
            }
            placed.add(chosen ?: Rect(left, top, left + s.w, top + s.h))
        }
        return placed
    }
}

object Crop {
    /** Pixel rectangle around [box] with [pad] extra on each side, clamped to the image. */
    fun rect(box: Box, imgW: Int, imgH: Int, pad: Float = 0.08f): IntRect {
        val px = box.w * pad
        val py = box.h * pad
        val x0 = ((box.x - px) * imgW).toInt().coerceIn(0, imgW - 1)
        val y0 = ((box.y - py) * imgH).toInt().coerceIn(0, imgH - 1)
        val x1 = ((box.right + px) * imgW).toInt().coerceIn(x0 + 1, imgW)
        val y1 = ((box.bottom + py) * imgH).toInt().coerceIn(y0 + 1, imgH)
        return IntRect(x0, y0, x1 - x0, y1 - y0)
    }
}
