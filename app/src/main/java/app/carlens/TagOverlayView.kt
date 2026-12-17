package app.carlens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import app.carlens.core.Box
import app.carlens.core.Mask
import app.carlens.core.TagLayout
import app.carlens.core.TagSize
import app.carlens.core.Rect as TagRect

/**
 * Full-screen, touch-through view that draws an amber outline around each car and a price tag
 * above it. Main thread only.
 */
class TagOverlayView(context: Context) : View(context) {

    class Tag(val box: Box, val title: String, val subtitle: String, val isNew: Boolean)

    private var tags: List<Tag> = emptyList()
    private var rects: List<TagRect> = emptyList()

    private val density = resources.displayMetrics.density

    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val amber = 0xFFFFB000.toInt()
    private val ink = 0xFF1A1200.toInt()

    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = amber
        strokeWidth = 2.5f * density
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = amber
    }
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ink
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        textSize = sp(13f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        textSize = sp(12f)
        typeface = Typeface.DEFAULT
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = amber
        textSize = sp(9f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val padH = 10f * density
    private val padV = 6f * density
    private val pillPad = 5f * density
    private val radius = 8f * density

    init {
        isClickable = false
        isFocusable = false
    }

    fun hasTags(): Boolean = tags.isNotEmpty()

    fun clear() {
        if (tags.isEmpty()) return
        tags = emptyList()
        rects = emptyList()
        invalidate()
    }

    fun setTags(newTags: List<Tag>) {
        tags = newTags
        relayout()
        invalidate()
    }

    /** Hides the drawing without removing the window, so the next captured frame has no tags in it. */
    fun setHidden(hidden: Boolean) {
        visibility = if (hidden) INVISIBLE else VISIBLE
    }

    /** Grid cells covered by tags, so our own drawing is not mistaken for a change in the scene. */
    fun ignoreMask(cols: Int, rows: Int): BooleanArray? {
        val w = width
        val h = height
        if (rects.isEmpty() || w <= 0 || h <= 0) return null
        val boxes = rects.map { Box(it.left / w, it.top / h, it.width / w, it.height / h) }
        return Mask.fromBoxes(boxes, cols, rows)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        relayout()
    }

    private fun tagWidth(t: Tag): Float {
        var top = titlePaint.measureText(t.title)
        if (t.isNew) top += pillPaint.measureText("NEW") + pillPad * 2 + 6f * density
        val bottom = subPaint.measureText(t.subtitle)
        return maxOf(top, bottom) + padH * 2
    }

    private fun tagHeight(t: Tag): Float {
        val tf = titlePaint.fontMetrics
        val sf = subPaint.fontMetrics
        val lines = (tf.descent - tf.ascent) + if (t.subtitle.isNotEmpty()) (sf.descent - sf.ascent) else 0f
        return lines + padV * 2
    }

    private fun relayout() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (tags.isEmpty() || w <= 0f || h <= 0f) {
            rects = emptyList()
            return
        }
        val sizes = tags.map { TagSize(tagWidth(it), tagHeight(it)) }
        rects = TagLayout.place(tags.map { it.box }, sizes, w, h, margin = 8f * density, gap = 6f * density)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (tags.isEmpty() || rects.size != tags.size) return
        for (i in tags.indices) {
            val t = tags[i]
            val b = t.box
            canvas.drawRoundRect(
                RectF(b.x * w, b.y * h, b.right * w, b.bottom * h),
                radius * 0.75f, radius * 0.75f, outline,
            )

            val r = rects[i]
            canvas.drawRoundRect(RectF(r.left, r.top, r.right, r.bottom), radius, radius, fill)

            val tf = titlePaint.fontMetrics
            var y = r.top + padV - tf.ascent
            canvas.drawText(t.title, r.left + padH, y, titlePaint)

            if (t.isNew) {
                val pw = pillPaint.measureText("NEW")
                val px = r.left + padH + titlePaint.measureText(t.title) + 6f * density
                val pf = pillPaint.fontMetrics
                val ph = (pf.descent - pf.ascent) + 2f * density
                val pTop = y + tf.ascent + ((tf.descent - tf.ascent) - ph) / 2f
                canvas.drawRoundRect(RectF(px, pTop, px + pw + pillPad * 2, pTop + ph), ph / 2f, ph / 2f, dark)
                canvas.drawText("NEW", px + pillPad, pTop + 1f * density - pf.ascent, pillPaint)
            }

            if (t.subtitle.isNotEmpty()) {
                val sf = subPaint.fontMetrics
                y += tf.descent - sf.ascent
                canvas.drawText(t.subtitle, r.left + padH, y, subPaint)
            }
        }
    }
}
