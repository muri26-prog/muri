package com.muri.carlog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ParsingTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun parsesServiceDocument() {
        val reply = """
            Here is the result:
            {"document_type":"invoice","date":"2025-03-12","km":"98.450 km","workshop":"Avtoservis Novak, Kranj",
             "document_number":"R-2025-123","total_cost":"412,80 €","currency":"EUR",
             "vehicle":{"vin":"wvwzzz1kz6w000001","plate":"KR AB-123"},
             "items":[{"category":"OIL","description":"Olje 5W-30 4,5 l + oljni filter","part_number":"W 712/95","cost":89.9},
                      {"category":"brakes_front","description":"Ploščice in diski spredaj","cost":null},
                      {"category":"NONSENSE","description":"Čiščenje"}],
             "recommendations":["Priporočamo menjavo zadnjih ploščic"],
             "next_service":{"date":"2026-03-12","km":113450},
             "confidence":"high","warnings":[]}
        """.trimIndent()
        val result = CarAi.parseService(reply, "car", today)
        val r = result.record
        assertEquals(LocalDate.of(2025, 3, 12), r.date)
        assertEquals(98450, r.km)
        assertEquals(412.80, r.totalCost!!, 0.001)
        assertEquals(listOf(Category.OIL, Category.BRAKES_FRONT, Category.OTHER), r.items.map { it.category })
        assertEquals(113450, r.nextServiceKm)
        assertEquals("WVWZZZ1KZ6W000001", result.vin)
        assertEquals(1, r.recommendations.size)
        assertTrue(r.scanned)
    }

    @Test
    fun keepsRawTextWhenNotJson() {
        val result = CarAi.parseService("Sorry, the image is blurry.", "car", today)
        assertNotNull(result.rawText)
        assertEquals(today, result.record.date)
    }

    @Test
    fun parsesVehicleAndSchedule() {
        val v = CarAi.parseVehicle("""{"vin":"TMBJJ7NE5L0123456","make":"Škoda","model":"Octavia","year":2020,"power_kw":"110","first_registration":"2020-05-04"}""")
        assertEquals("Škoda", v.make)
        assertEquals(110, v.powerKw)
        assertEquals(LocalDate.of(2020, 5, 4), v.firstRegistration)

        val s = CarAi.parseSchedule("""{"summary":"Fiksni plan.","intervals":[
            {"category":"OIL","km":15000,"months":12,"applicable":true,"note":"VW 504 00"},
            {"category":"SPARK_PLUGS","km":null,"months":null,"applicable":false,"note":"dizel"},
            {"category":"FOO","km":1}],
            "sources":[{"title":"Manual","url":"https://example.com/m"},{"title":"bad","url":"ftp://x"}]}""")
        assertEquals(15000, s.intervals[Category.OIL]?.km)
        assertEquals(false, s.intervals[Category.SPARK_PLUGS]?.enabled)
        assertEquals(2, s.intervals.size)
        assertEquals(1, s.sources.size)
    }
}
