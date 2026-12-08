package com.muri.carlog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OcrParserTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun readsRegistrationCertificate() {
        val text = """
            REPUBLIKA SLOVENIJA
            PROMETNO DOVOLJENJE
            A KR AB-123
            B 14.05.2019
            D.1 FORD
            D.2 DXA/CWS
            D.3 FOCUS
            E
            WF0NXXGCHNKA12345
            P.1 1499
            P.2 88
            P.3 DIZEL
            Velja do: 14.05.2027
        """.trimIndent()
        val v = OcrParser.parseVehicle(text, today)
        assertEquals("WF0NXXGCHNKA12345", v.vin)
        assertEquals("Ford", v.make)
        assertEquals("Focus", v.model)
        assertEquals("KR AB-123", v.plate)
        assertEquals(LocalDate.of(2019, 5, 14), v.firstRegistration)
        assertEquals(2019, v.year)
        assertEquals(1499, v.displacementCcm)
        assertEquals(88, v.powerKw)
        assertEquals("dizel", v.fuel)
        assertEquals(LocalDate.of(2027, 5, 14), v.registrationExpiry)
    }

    @Test
    fun findsVinWithOcrNoise() {
        // Spaces and a letter O instead of zero, as OCR often reads a VIN plate.
        assertEquals("WVWZZZ1KZ6W000001", OcrParser.findVin("Fahrzeug-Ident.-Nr.\nWVW ZZZ 1KZ 6W OOO OO1\n1650 kg"))
        assertNull(OcrParser.findVin("Telefon 041 123 456 Račun 2025-000123 Skupaj 412,80"))
    }

    @Test
    fun readsServiceInvoice() {
        val text = """
            AVTOSERVIS NOVAK d.o.o.
            Cesta 1, 4000 Kranj
            RAČUN št. 2025-0412
            Datum: 12.03.2025
            Stanje km: 98.450
            Motorno olje 5W-30 4,5 l      62,10
            Oljni filter W 712/95          12,40
            Zračni filter C 30 005         18,90
            Zavorne ploščice spredaj       79,00
            Delo                           85,00
            Priporočamo menjavo zadnjih zavornih diskov.
            Naslednji servis: 12.03.2026 ali 113.450 km
            ZA PLAČILO EUR 412,80
        """.trimIndent()
        val r = OcrParser.parseService(text, "car", today).record
        assertEquals(LocalDate.of(2025, 3, 12), r.date)
        assertEquals(98450, r.km)
        assertEquals(412.80, r.totalCost!!, 0.001)
        assertEquals("AVTOSERVIS NOVAK d.o.o.", r.workshop)
        assertEquals("2025-0412", r.documentNumber)
        assertEquals(listOf(Category.OIL, Category.AIR_FILTER, Category.BRAKES_FRONT), r.items.map { it.category })
        assertEquals(62.10, r.items.first().cost!!, 0.001)
        assertEquals(1, r.recommendations.size)
        assertEquals(LocalDate.of(2026, 3, 12), r.nextServiceDate)
        assertEquals(113450, r.nextServiceKm)
    }

    @Test
    fun tyreChangeSeasonFromDate() {
        assertEquals(Category.TYRES_WINTER, OcrParser.categoryOf("menjava pnevmatik in centriranje", LocalDate.of(2025, 11, 3)))
        assertEquals(Category.TYRES_SUMMER, OcrParser.categoryOf("menjava pnevmatik", LocalDate.of(2025, 4, 3)))
        assertEquals(Category.TYRES_WINTER, OcrParser.categoryOf("montaža zimskih pnevmatik"))
        assertEquals(Category.TYRES_NEW, OcrParser.categoryOf("pnevmatika michelin 205/55 r16 91h"))
        assertEquals(Category.GLOW_PLUGS, OcrParser.categoryOf("grelne svečke bosch"))
        assertEquals(Category.BRAKES_REAR, OcrParser.categoryOf("zavorni diski zadaj"))
    }

    @Test
    fun odometerFromDashboardPhoto() {
        assertEquals(123456, OcrParser.odometer("ODO 123456 km\nTRIP 345.6"))
        assertTrue(OcrParser.amounts("Skupaj 1.234,56 €").contains(1234.56))
    }
}
