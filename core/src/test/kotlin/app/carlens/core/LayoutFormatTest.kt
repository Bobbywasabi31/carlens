package app.carlens.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutFormatTest {
    @Test
    fun moneyFormats() {
        assertEquals("", Fmt.money(null))
        assertEquals("$950", Fmt.money(950))
        assertEquals("$8.5k", Fmt.money(8_500))
        assertEquals("$17.5k", Fmt.money(17_500))
        assertEquals("$20k", Fmt.money(20_000))
        assertEquals("$250k", Fmt.money(250_000))
        assertEquals("$476k", Fmt.money(475_500))
        assertEquals("$2.9M", Fmt.money(2_900_000))
        assertEquals("$2M", Fmt.money(2_000_000))
        assertEquals("$15.5k\u2013$19.5k", Fmt.range(15_500, 19_500))
        assertEquals("", Fmt.range(null, 19_500))
    }

    @Test
    fun yearFormats() {
        assertEquals("", Fmt.years(null, null))
        assertEquals("2019", Fmt.years(2019, 2019))
        assertEquals("2019", Fmt.years(2019, null))
        assertEquals("2021", Fmt.years(null, 2021))
        assertEquals("2019\u201321", Fmt.years(2019, 2021))
        assertEquals("2008\u201309", Fmt.years(2008, 2009))
        assertEquals("1998\u20132001", Fmt.years(1998, 2001))
    }

    @Test
    fun tagText() {
        assertEquals("Honda Civic EX", Fmt.title("Honda", "Civic", "EX"))
        assertEquals("Honda Civic", Fmt.title("Honda", "Civic", ""))
        assertEquals("2019\u201321 \u00b7 ~$17.5k", Fmt.subtitle(2019, 2021, 17_500))
        assertEquals("2024 \u00b7 new $41k", Fmt.subtitle(2024, 2024, 41_000, true))
        assertEquals("~$17.5k", Fmt.subtitle(null, null, 17_500))
        assertEquals("", Fmt.subtitle(null, null, null))
    }

    @Test
    fun tagSitsAboveItsCar() {
        val r = TagLayout.place(listOf(Box(0.4f, 0.5f, 0.2f, 0.2f)), listOf(TagSize(200f, 60f)), 1000f, 2000f)[0]
        assertEquals(400f, r.left, 0.01f)
        assertEquals(1000f - 60f - 6f, r.top, 0.01f)
    }

    @Test
    fun tagDropsInsideWhenThereIsNoRoomAbove() {
        val r = TagLayout.place(listOf(Box(0.4f, 0.01f, 0.2f, 0.2f)), listOf(TagSize(200f, 60f)), 1000f, 2000f)[0]
        assertTrue(r.top >= 8f)
        assertTrue(r.top > 20f - 1f)
    }

    @Test
    fun tagsStayInsideTheView() {
        val boxes = listOf(Box(0.95f, 0.95f, 0.05f, 0.05f), Box(0f, 0f, 0.1f, 0.1f))
        val sizes = listOf(TagSize(300f, 80f), TagSize(300f, 80f))
        for (r in TagLayout.place(boxes, sizes, 1000f, 2000f)) {
            assertTrue(r.left >= 8f && r.top >= 8f)
            assertTrue(r.right <= 1000f - 8f + 0.01f)
            assertTrue(r.bottom <= 2000f - 8f + 0.01f)
        }
    }

    @Test
    fun tagsForCarsAtTheSameSpotDoNotOverlap() {
        val b = Box(0.3f, 0.4f, 0.3f, 0.2f)
        val rects = TagLayout.place(listOf(b, b, b), List(3) { TagSize(220f, 70f) }, 1000f, 2000f)
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertFalse("tags $i and $j overlap", rects[i].intersects(rects[j]))
        }
    }

    @Test
    fun cropAddsPaddingAndStaysInsideTheImage() {
        val c = Crop.rect(Box(0.5f, 0.5f, 0.2f, 0.2f), 1000, 2000, pad = 0.1f)
        // 10 percent of the box size added on each side (float rounding may move a pixel)
        assertEquals(480.0, c.x.toDouble(), 1.0)
        assertEquals(960.0, c.y.toDouble(), 1.0)
        assertEquals(240.0, c.w.toDouble(), 2.0)
        assertEquals(480.0, c.h.toDouble(), 2.0)
        val edge = Crop.rect(Box(0.9f, 0.9f, 0.1f, 0.1f), 1000, 2000, pad = 0.5f)
        assertTrue(edge.x + edge.w <= 1000 && edge.y + edge.h <= 2000)
        assertTrue(edge.w > 0 && edge.h > 0)
    }
}
