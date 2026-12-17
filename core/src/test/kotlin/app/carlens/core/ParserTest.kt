package app.carlens.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ParserTest {
    private val civic =
        """{"box":[0.1,0.4,0.3,0.25],"make":"Honda","model":"Civic","trim":"EX","year_from":2019,"year_to":2021,"price":17500,"price_low":15500,"price_high":19500,"new":false,"conf":0.8}"""

    @Test
    fun parsesTheDocumentedShape() {
        val cars = CarParser.parse("""{"cars":[$civic]}""")
        assertEquals(1, cars.size)
        val c = cars[0]
        assertEquals("Honda", c.make)
        assertEquals("Civic", c.model)
        assertEquals("EX", c.trim)
        assertEquals(2019, c.yearFrom)
        assertEquals(2021, c.yearTo)
        assertEquals(17500, c.price)
        assertEquals(15500, c.priceLow)
        assertEquals(19500, c.priceHigh)
        assertEquals(0.8f, c.conf, 0.001f)
        assertEquals(0.1f, c.box.x, 0.001f)
        assertEquals(0.25f, c.box.h, 0.001f)
        assertEquals("honda|civic", c.key)
    }

    @Test
    fun toleratesCodeFencesAndChatter() {
        val text = "Sure! Here you go:\n```json\n{\"cars\":[$civic]}\n```\nHope that helps."
        assertEquals(1, CarParser.parse(text).size)
    }

    @Test
    fun acceptsABareArray() {
        assertEquals(1, CarParser.parse("[$civic]").size)
    }

    @Test
    fun emptyCarsIsFine() {
        assertTrue(CarParser.parse("""{"cars":[]}""").isEmpty())
    }

    @Test
    fun garbageThrows() {
        try {
            CarParser.parse("I can't see any cars here.")
            fail("expected CarParseException")
        } catch (e: CarParseException) {
            // expected
        }
        try {
            CarParser.parse("""{"vehicles":[]}""")
            fail("expected CarParseException")
        } catch (e: CarParseException) {
            // expected
        }
    }

    @Test
    fun dropsCarsWithoutMakeOrModelOrBox() {
        val text = """{"cars":[
            {"box":[0.1,0.1,0.2,0.2],"make":"","model":"X","conf":0.9},
            {"box":[0.1,0.1,0.2,0.2],"make":"Ford","model":null,"conf":0.9},
            {"make":"Ford","model":"F-150","conf":0.9},
            {"box":[0.1,0.1],"make":"Ford","model":"F-150","conf":0.9},
            {"box":[0.1,0.1,0.2,0.2],"make":"Ford","model":"F-150","conf":0.9}
        ]}"""
        val cars = CarParser.parse(text)
        assertEquals(1, cars.size)
        assertEquals("F-150", cars[0].model)
    }

    @Test
    fun percentBoxesAreScaledToFractions() {
        val c = CarParser.parse("""{"cars":[{"box":[10,40,30,25],"make":"A","model":"B","conf":0.9}]}""")[0]
        assertEquals(0.10f, c.box.x, 0.001f)
        assertEquals(0.40f, c.box.y, 0.001f)
        assertEquals(0.30f, c.box.w, 0.001f)
        assertEquals(0.25f, c.box.h, 0.001f)
    }

    @Test
    fun boxesAreClampedInsideTheFrame() {
        val c = CarParser.parse("""{"cars":[{"box":[0.95,0.97,0.5,0.5],"make":"A","model":"B","conf":0.9}]}""")[0]
        assertTrue(c.box.right <= 1.0001f)
        assertTrue(c.box.bottom <= 1.0001f)
        assertTrue(c.box.w >= 0.0199f)
        val tiny = CarParser.parse("""{"cars":[{"box":[0.5,0.5,0,0],"make":"A","model":"B","conf":0.9}]}""")[0]
        assertTrue(tiny.box.w >= 0.03f && tiny.box.h >= 0.03f)
    }

    @Test
    fun yearsPricesAndConfidenceAreSanitised() {
        val text = """{"cars":[{"box":[0.1,0.1,0.2,0.2],"make":"A","model":"B",
            "year_from":2022,"year_to":2020,"price":"${'$'}17,500","price_low":20000,"price_high":15000,"new":"true","conf":7}]}"""
        val c = CarParser.parse(text)[0]
        assertEquals(2020, c.yearFrom)
        assertEquals(2022, c.yearTo)
        assertEquals(17500, c.price)
        assertEquals(15000, c.priceLow)
        assertEquals(20000, c.priceHigh)
        assertTrue(c.isNew)
        assertEquals(1f, c.conf, 0.0001f)
    }

    @Test
    fun badYearsBecomeNullAndPriceFallsBackToTheMiddleOfTheRange() {
        val text = """{"cars":[{"box":[0.1,0.1,0.2,0.2],"make":"A","model":"B",
            "year_from":19,"year_to":"soon","price_low":10000,"price_high":20000}]}"""
        val c = CarParser.parse(text)[0]
        assertNull(c.yearFrom)
        assertNull(c.yearTo)
        assertEquals(15000, c.price)
        assertEquals(0.5f, c.conf, 0.0001f)
    }

    @Test
    fun miniJsonRoundTripsAwkwardStrings() {
        val m = linkedMapOf<String, Any?>("a" to "quote \" slash \\ newline \n tab \t ctl \u0001 é", "n" to 17500, "d" to 0.25, "b" to true, "z" to null, "l" to listOf(1, "x"))
        val back = J.obj(MiniJson.parse(MiniJson.stringify(m)))!!
        assertEquals(m["a"], back["a"])
        assertEquals(17500.0, back["n"] as Double, 0.0)
        assertEquals(0.25, back["d"] as Double, 0.0)
        assertEquals(true, back["b"])
        assertNull(back["z"])
        assertEquals(listOf(1.0, "x"), back["l"])
    }

    @Test
    fun miniJsonRejectsBrokenInput() {
        for (bad in listOf("", "{", "{\"a\":}", "[1,2", "{\"a\":1} x", "nul", "\"abc")) {
            try {
                MiniJson.parse(bad)
                fail("should have rejected: $bad")
            } catch (e: JsonException) {
                // expected
            }
        }
    }

    @Test
    fun promptHasTheKeyInstructions() {
        val p = CarPrompt.text
        assertTrue(p.contains("JSON only"))
        assertTrue(p.contains("license plates"))
        assertTrue(p.contains("{\"cars\":[]}"))
    }
}
