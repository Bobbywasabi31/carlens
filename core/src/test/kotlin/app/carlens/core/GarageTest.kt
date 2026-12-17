package app.carlens.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GarageTest {
    private fun det(make: String = "Honda", model: String = "Civic", conf: Float = 0.8f, price: Int? = 17500) = Detection(
        box = Box(0.1f, 0.2f, 0.3f, 0.2f), make = make, model = model, trim = "EX",
        yearFrom = 2019, yearTo = 2021, price = price, priceLow = 15500, priceHigh = 19500,
        isNew = false, conf = conf,
    )

    @Test
    fun newCarIsAddedAndNeedsAThumbnail() {
        val book = GarageBook()
        val out = book.recordScan(listOf(det()), 1_000)
        assertEquals(Status.NEW, out[0].status)
        assertTrue(out[0].needsThumb)
        assertEquals(1, book.size)
        assertEquals(1, book.get("honda|civic")!!.seen)
    }

    @Test
    fun unsureCarsAreNotStored() {
        val book = GarageBook()
        val out = book.recordScan(listOf(det(conf = 0.3f)), 1_000)
        assertEquals(Status.UNSURE, out[0].status)
        assertFalse(out[0].needsThumb)
        assertEquals(0, book.size)
    }

    @Test
    fun theSameCarSeenAgainSoonDoesNotCountAgain() {
        val book = GarageBook()
        book.recordScan(listOf(det()), 1_000)
        val out = book.recordScan(listOf(det()), 5_000)
        assertEquals(Status.KNOWN, out[0].status)
        assertEquals(1, book.get("honda|civic")!!.seen)
        assertEquals(5_000L, book.get("honda|civic")!!.lastSeenMs)
    }

    @Test
    fun aLaterEncounterCounts() {
        val book = GarageBook()
        book.recordScan(listOf(det()), 1_000)
        book.recordScan(listOf(det()), 1_000 + GarageBook.ENCOUNTER_GAP_MS + 1)
        assertEquals(2, book.get("honda|civic")!!.seen)
    }

    @Test
    fun aClearlyBetterSightingReplacesTheDetailsAndThumbnail() {
        val book = GarageBook()
        book.recordScan(listOf(det(conf = 0.6f, price = 15000)), 1_000)
        book.setThumb("honda|civic", "honda_civic.jpg")
        val same = book.recordScan(listOf(det(conf = 0.62f, price = 16000)), 2_000)
        assertFalse(same[0].needsThumb)
        assertEquals(15000, book.get("honda|civic")!!.price)
        val better = book.recordScan(listOf(det(conf = 0.9f, price = 18000)), 3_000)
        assertTrue(better[0].needsThumb)
        assertEquals(18000, book.get("honda|civic")!!.price)
        assertEquals(0.9f, book.get("honda|civic")!!.bestConf, 0.001f)
        assertEquals("honda_civic.jpg", book.get("honda|civic")!!.thumb)
    }

    @Test
    fun aKnownCarWithoutAThumbnailAsksForOne() {
        val book = GarageBook()
        book.recordScan(listOf(det()), 1_000)
        val out = book.recordScan(listOf(det()), 2_000)
        assertTrue(out[0].needsThumb)
    }

    @Test
    fun duplicatesInOneFrameCollapseToTheMostConfident() {
        val book = GarageBook()
        val out = book.recordScan(listOf(det(conf = 0.6f), det(conf = 0.9f), det(model = "Accord")), 1_000)
        assertEquals(2, out.size)
        assertEquals(0.9f, book.get("honda|civic")!!.bestConf, 0.001f)
        assertEquals(2, book.size)
    }

    @Test
    fun keysIgnoreCaseAndPunctuation() {
        assertEquals(CarKey.of("W Motors", "Fenyr SuperSport"), CarKey.of("w motors", "FENYR  supersport"))
        assertEquals("mercedes-benz|g-class", CarKey.of("Mercedes-Benz", "G-Class"))
    }

    @Test
    fun removeDeletesTheEntry() {
        val book = GarageBook()
        book.recordScan(listOf(det()), 1_000)
        assertNotNull(book.remove("honda|civic"))
        assertNull(book.get("honda|civic"))
        assertNull(book.remove("honda|civic"))
    }

    @Test
    fun entriesComeBackMostRecentFirst() {
        val book = GarageBook()
        book.recordScan(listOf(det(model = "Civic")), 1_000)
        book.recordScan(listOf(det(model = "Accord")), 2_000)
        assertEquals("Accord", book.entries[0].model)
    }

    @Test
    fun jsonRoundTripKeepsEverything() {
        val book = GarageBook()
        book.recordScan(listOf(det(), det(make = "W Motors", model = "Fenyr SuperSport", price = 2_000_000)), 1_000)
        book.setThumb("honda|civic", GarageBook.thumbName("honda|civic"))
        val back = GarageBook.fromJsonString(book.toJsonString())
        assertEquals(2, back.size)
        val c = back.get("honda|civic")!!
        assertEquals("Honda", c.make)
        assertEquals(17500, c.price)
        assertEquals(15500, c.priceLow)
        assertEquals(2019, c.yearFrom)
        assertEquals(0.8f, c.bestConf, 0.001f)
        assertEquals("honda_civic.jpg", c.thumb)
        assertEquals(2_000_000, back.get("w-motors|fenyr-supersport")!!.price)
        assertNull(back.get("w-motors|fenyr-supersport")!!.thumb)
    }

    @Test
    fun unreadableJsonGivesAnEmptyBook() {
        assertEquals(0, GarageBook.fromJsonString("not json").size)
        assertEquals(0, GarageBook.fromJsonString("""{"cars":"nope"}""").size)
        assertEquals(0, GarageBook.fromJsonString("""{"cars":[{"key":"","make":"A","model":"B"}]}""").size)
    }
}
