package com.muri.carlog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RemindersTest {
    private val car = Vehicle(id = "car", make = "Škoda", model = "Octavia", firstRegistration = LocalDate.of(2020, 1, 1))

    private fun record(date: String, km: Int?, vararg cats: Category, next: Int? = null) = ServiceRecord(
        vehicleId = "car", date = LocalDate.parse(date), km = km,
        items = cats.map { ServiceItem(it, it.label) }, nextServiceKm = next,
    )

    @Test
    fun oilChangeDueByKmBeforeDate() {
        val today = LocalDate.of(2026, 6, 1)
        val records = listOf(record("2025-12-01", 90_000, Category.OIL))
        val v = car.copy(currentKm = 104_000, currentKmDate = today)
        val oil = ReminderEngine.reminders(v, records, today).first { it.category == Category.OIL && it.key.startsWith("interval") }
        assertEquals(105_000, oil.dueKm)
        assertEquals(Status.DUE_SOON, oil.status) // 1.000 km left, within the 1.500 km window
    }

    @Test
    fun overdueByDate() {
        val today = LocalDate.of(2026, 6, 1)
        val records = listOf(record("2024-01-10", 50_000, Category.BRAKE_FLUID))
        val r = ReminderEngine.reminders(car.copy(currentKm = 60_000, currentKmDate = today), records, today)
            .first { it.category == Category.BRAKE_FLUID }
        assertEquals(Status.OVERDUE, r.status)
        assertEquals(LocalDate.of(2026, 1, 10), r.dueDate)
    }

    @Test
    fun neverLoggedButPastIntervalAsksToCheck() {
        val today = LocalDate.of(2026, 6, 1)
        val r = ReminderEngine.reminders(car.copy(currentKm = 130_000, currentKmDate = today), emptyList(), today)
            .first { it.category == Category.TIMING_BELT }
        assertEquals(Status.CHECK, r.status)
    }

    @Test
    fun vehicleIntervalOverridesAndDisables() {
        val v = car.copy(intervals = mapOf(
            Category.OIL to IntervalSetting(km = 30_000, months = 24),
            Category.SPARK_PLUGS to IntervalSetting(enabled = false),
        ))
        assertEquals(30_000, v.intervalFor(Category.OIL)?.km)
        assertNull(v.intervalFor(Category.SPARK_PLUGS))
        assertNull(v.intervalFor(Category.BRAKES_FRONT))
    }

    @Test
    fun kmEstimateUsesDrivingRate() {
        val records = listOf(record("2025-01-01", 20_000), record("2026-01-01", 40_000))
        val est = ReminderEngine.estimateKm(car, records, LocalDate.of(2026, 7, 2))
        assertNotNull(est)
        // 20.000 km in the last year (~54.8 km/day), projected 182 days past the last reading.
        assertTrue(est!!.km in 49_500..50_500)
        // A single reading falls back to the average since first registration.
        val single = ReminderEngine.estimateKm(car, listOf(record("2026-01-01", 40_000)), LocalDate.of(2026, 7, 2))!!
        assertTrue(single.km in 43_000..43_700)
    }

    @Test
    fun winterTyreReminderInNovember() {
        val records = listOf(record("2026-04-01", null, Category.TYRES_SUMMER))
        val due = ReminderEngine.seasonalTyres(records, LocalDate.of(2026, 10, 20))
        assertEquals(Status.DUE_SOON, due?.status)
        val late = ReminderEngine.seasonalTyres(records, LocalDate.of(2026, 11, 20))
        assertEquals(Status.OVERDUE, late?.status)
        val fitted = records + record("2026-11-02", null, Category.TYRES_WINTER)
        assertNull(ReminderEngine.seasonalTyres(fitted.sortedByDescending { it.date }, LocalDate.of(2026, 12, 1)))
        assertEquals(Status.DUE_SOON, ReminderEngine.seasonalTyres(fitted.sortedByDescending { it.date }, LocalDate.of(2027, 3, 20))?.status)
    }

    @Test
    fun nextServiceFromDocument() {
        val today = LocalDate.of(2026, 6, 1)
        val records = listOf(record("2026-01-01", 40_000, Category.SERVICE, next = 41_000))
        val r = ReminderEngine.reminders(car.copy(currentKm = 41_200, currentKmDate = today), records, today)
            .first { it.key.startsWith("next-service") }
        assertEquals(Status.OVERDUE, r.status)
    }

    @Test
    fun formatsKmSlovenian() {
        assertEquals("123.456 km", fmtKm(123456))
        assertEquals("950 km", fmtKm(950))
    }

    @Test
    fun appDataRoundTrip() {
        val data = AppData(vehicles = listOf(car.copy(intervals = mapOf(Category.OIL to IntervalSetting(10_000, 12)))),
            records = listOf(record("2026-01-01", 1000, Category.OIL)))
        val back = AppData.decode(data.encode())
        assertEquals(data, back)
    }
}
