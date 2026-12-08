package com.muri.carlog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class VinTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun decodesEuropeanVin() {
        val info = VinDecoder.decode("WVWZZZ1KZ6W000001", today)
        assertTrue(info.valid)
        assertEquals("Volkswagen", info.manufacturer)
        assertEquals("Nemčija", info.country)
        assertEquals(2006, info.modelYearGuess)
        assertNull("EU VINs use Z at position 9, no check digit", info.checkDigitOk)
    }

    @Test
    fun validatesNorthAmericanCheckDigit() {
        // Standard textbook example VIN with a valid check digit.
        assertEquals('X', VinDecoder.checkDigit("1M8GDM9AXKP042788"))
        assertEquals(true, VinDecoder.decode("1M8GDM9AXKP042788", today).checkDigitOk)
        assertEquals(false, VinDecoder.decode("1M8GDM9A1KP042788", today).checkDigitOk)
    }

    @Test
    fun normalizesOcrMistakesAndLength() {
        assertEquals("WVWZZZ1KZ6W000001", VinDecoder.normalize("wvw zzz 1kz 6w ooo oo1"))
        val short = VinDecoder.decode("WVWZZZ1KZ6W", today)
        assertFalse(short.valid)
    }

    @Test
    fun modelYearPicksLatestNonFutureCycle() {
        assertEquals(2010, VinDecoder.modelYear('A', 2027))
        assertEquals(2026, VinDecoder.modelYear('T', 2027))
        assertEquals(2027, VinDecoder.modelYear('V', 2027))
        assertNull(VinDecoder.modelYear('U', 2027))
    }
}
