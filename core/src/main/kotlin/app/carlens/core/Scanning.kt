package app.carlens.core

/** A coarse brightness grid of a frame, used to tell whether the screen has changed. */
class Signature(val cols: Int, val rows: Int, val luma: IntArray) {
    init {
        require(luma.size == cols * rows) { "luma size must be cols*rows" }
    }
}

object Luma {
    fun of(r: Int, g: Int, b: Int): Int = (r * 299 + g * 587 + b * 114) / 1000
}

object ChangeDetector {
    /**
     * Fraction (0..1) of grid cells whose brightness moved by more than [cellDelta].
     * Cells flagged in [ignore] (where our own tags are drawn) are skipped.
     * With no earlier signature, or a different grid, everything counts as changed.
     */
    fun diff(a: Signature?, b: Signature, ignore: BooleanArray? = null, cellDelta: Int = 24): Float {
        if (a == null || a.cols != b.cols || a.rows != b.rows) return 1f
        var compared = 0
        var changed = 0
        for (i in b.luma.indices) {
            if (ignore != null && i < ignore.size && ignore[i]) continue
            compared++
            if (Math.abs(a.luma[i] - b.luma[i]) > cellDelta) changed++
        }
        return if (compared == 0) 0f else changed.toFloat() / compared
    }
}

object Mask {
    /** Marks each grid cell whose centre lies inside any of [boxes] (fractions of the frame). */
    fun fromBoxes(boxes: List<Box>, cols: Int, rows: Int): BooleanArray {
        val m = BooleanArray(cols * rows)
        for (r in 0 until rows) {
            val cy = (r + 0.5f) / rows
            for (c in 0 until cols) {
                val cx = (c + 0.5f) / cols
                for (b in boxes) {
                    if (cx >= b.x && cx <= b.right && cy >= b.y && cy <= b.bottom) {
                        m[r * cols + c] = true
                        break
                    }
                }
            }
        }
        return m
    }
}

enum class Decision { SCAN, WAIT, CAP_REACHED }

/**
 * Decides when a frame is worth sending to the model. Every call costs money, so a frame is sent
 * only when the screen has changed since the last scanned frame, nothing is in flight, the minimum
 * gap has passed, and the session cap has not been reached.
 */
class ScanPolicy(
    val minIntervalMs: Long,
    val maxCalls: Int,
    /** Fraction of grid cells that must differ from the last scanned frame to justify another call. */
    val changeThreshold: Float = 0.08f,
    /** Beyond this the old tags no longer line up with the screen and are removed. */
    val staleThreshold: Float = 0.35f,
) {
    fun decide(
        nowMs: Long,
        lastScanAtMs: Long?,
        busy: Boolean,
        changed: Float,
        callsSoFar: Int,
        backoffUntilMs: Long,
    ): Decision {
        if (callsSoFar >= maxCalls) return Decision.CAP_REACHED
        if (busy) return Decision.WAIT
        if (nowMs < backoffUntilMs) return Decision.WAIT
        if (lastScanAtMs == null) return Decision.SCAN
        if (changed < changeThreshold) return Decision.WAIT
        if (nowMs - lastScanAtMs < minIntervalMs) return Decision.WAIT
        return Decision.SCAN
    }

    fun tagsStale(changed: Float): Boolean = changed >= staleThreshold

    companion object {
        /** Wait before retrying after the n-th failure in a row (n starts at 1): 4 s, 8 s, 16 s, then 30 s. */
        fun backoffMs(consecutiveErrors: Int): Long {
            if (consecutiveErrors <= 0) return 0L
            val shift = minOf(consecutiveErrors - 1, 3)
            return minOf(4_000L shl shift, 30_000L)
        }
    }
}
