package com.muri.carlog.core

import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

enum class Status(val label: String, val rank: Int) {
    OVERDUE("Zapadlo", 0),
    DUE_SOON("Kmalu", 1),
    CHECK("Preveri", 2),
    OK("V redu", 3),
    UNKNOWN("Ni podatka", 4),
}

data class Reminder(
    /** Stable id, used to avoid repeating the same notification. */
    val key: String,
    val title: String,
    val detail: String,
    val status: Status,
    val category: Category? = null,
    val dueDate: LocalDate? = null,
    val dueKm: Int? = null,
    val lastDate: LocalDate? = null,
    val lastKm: Int? = null,
)

data class ReminderSettings(val soonDays: Int = 30, val soonKm: Int = 1_500, val kmStaleDays: Int = 45)

/** Odometer estimate from the readings we have (records, manual entries, first registration). */
data class KmEstimate(
    val km: Int,
    val asOf: LocalDate,
    val kmPerDay: Double?,
    val lastReadingDate: LocalDate,
    val lastReadingKm: Int,
) {
    /** Estimated reading on [date]. */
    fun at(date: LocalDate): Int =
        km + ((kmPerDay ?: 0.0) * ChronoUnit.DAYS.between(asOf, date)).roundToInt().coerceAtLeast(0)

    /** Day the odometer is expected to reach [target], or null without a driving rate. */
    fun dateFor(target: Int): LocalDate? {
        val rate = kmPerDay?.takeIf { it > 0.5 } ?: return null
        val days = ((target - km) / rate).roundToInt()
        return asOf.plusDays(days.toLong())
    }
}

object ReminderEngine {

    fun estimateKm(vehicle: Vehicle, records: List<ServiceRecord>, today: LocalDate): KmEstimate? {
        val points = buildList {
            records.forEach { r -> r.km?.let { add(r.date to it) } }
            if (vehicle.currentKm != null) add((vehicle.currentKmDate ?: today) to vehicle.currentKm)
        }.filter { !it.first.isAfter(today) }.sortedBy { it.first }
        if (points.isEmpty()) return null
        val latest = points.maxWith(compareBy<Pair<LocalDate, Int>> { it.first }.thenBy { it.second })
        // Recent readings describe current driving best; with too short a history,
        // first registration at 0 km anchors the average.
        val readingsSpan = ChronoUnit.DAYS.between(points.first().first, latest.first)
        val anchors = if (readingsSpan >= 90) points else points + listOfNotNull(vehicle.firstRegistration?.let { it to 0 })
        val earliest = anchors.minBy { it.first }
        val span = ChronoUnit.DAYS.between(earliest.first, latest.first)
        val rate = if (span >= 30 && latest.second > earliest.second) {
            (latest.second - earliest.second).toDouble() / span
        } else null
        val estimate = KmEstimate(latest.second, latest.first, rate, latest.first, latest.second)
        return estimate.copy(km = estimate.at(today), asOf = today)
    }

    fun reminders(
        vehicle: Vehicle,
        allRecords: List<ServiceRecord>,
        today: LocalDate = LocalDate.now(),
        settings: ReminderSettings = ReminderSettings(),
    ): List<Reminder> {
        val records = allRecords.filter { it.vehicleId == vehicle.id }.sortedByDescending { it.date }
        val km = estimateKm(vehicle, records, today)
        val out = mutableListOf<Reminder>()

        for (category in Category.entries) {
            val interval = vehicle.intervalFor(category) ?: continue
            out += intervalReminder(vehicle, category, interval, records, km, today, settings)
        }

        // Next service printed on the most recent document that has one.
        records.firstOrNull { it.nextServiceDate != null || it.nextServiceKm != null }?.let { r ->
            val newerService = records.any { it.date.isAfter(r.date) && Category.SERVICE in it.categories }
            if (!newerService) {
                out += dueReminder(
                    key = "next-service-${r.id}", title = "Naslednji servis (po servisnem nalogu)",
                    category = Category.SERVICE, dueDate = r.nextServiceDate, dueKm = r.nextServiceKm,
                    lastDate = r.date, lastKm = r.km, km = km, today = today, settings = settings,
                    extra = r.workshop.ifBlank { null }?.let { "Servis: $it" },
                )
            }
        }

        vehicle.registrationExpiry?.let {
            out += dateReminder("registration", "Registracija in tehnični pregled", it, today, settings, Category.INSPECTION)
        }
        vehicle.insuranceExpiry?.let {
            out += dateReminder("insurance", "Zavarovanje (AO / kasko)", it, today, settings, null)
        }
        if (vehicle.seasonalTyres) seasonalTyres(records, today)?.let { out += it }

        // Work the workshop recommended on the latest document that lists recommendations.
        records.firstOrNull { it.recommendations.isNotEmpty() }
            ?.takeIf { ChronoUnit.MONTHS.between(it.date, today) < 12 }
            ?.let { r ->
                r.recommendations.forEachIndexed { i, text ->
                    out += Reminder(
                        key = "rec-${r.id}-$i", title = "Priporočilo servisa", detail = "$text (${fmt(r.date)})",
                        status = Status.CHECK, lastDate = r.date, lastKm = r.km,
                    )
                }
            }

        vehicle.insights?.let { out += insightReminders(it, km?.km) }

        if (km != null && ChronoUnit.DAYS.between(km.lastReadingDate, today) > settings.kmStaleDays) {
            out += Reminder(
                key = "km-stale", title = "Posodobite stanje kilometrov",
                detail = "Zadnji vpis: ${fmtKm(km.lastReadingKm)} " +
                    "(${fmt(km.lastReadingDate)}). Ocena danes: ${fmtKm(km.km)}. Opomniki po km so točni le s svežim stanjem.",
                status = Status.CHECK,
            )
        } else if (km == null) {
            out += Reminder(
                key = "km-missing", title = "Vnesite stanje kilometrov",
                detail = "Brez stanja kilometrov ni mogoče izračunati opomnikov po prevoženih km.",
                status = Status.CHECK,
            )
        }

        return out.sortedWith(compareBy<Reminder> { it.status.rank }.thenBy { it.dueDate ?: LocalDate.MAX })
    }

    /**
     * Recalls to check at the dealer, and known faults whose typical mileage the car is reaching
     * (from 10 000 km before the range to its end). Items the user marked as checked are skipped.
     */
    fun insightReminders(insights: VehicleInsights, km: Int?): List<Reminder> {
        val out = mutableListOf<Reminder>()
        if (insights.recalls.isNotEmpty()) {
            val key = "recalls-" + insights.recalls.map { it.id }.sorted().joinToString().hashCode().toUInt().toString(16)
            if (key !in insights.dismissed) {
                val names = insights.recalls.take(4).joinToString("; ") { it.component.ifBlank { it.id }.substringBefore(':').lowercase() }
                out += Reminder(
                    key = key,
                    title = "Odpoklici: ${insights.recalls.size} za ta model",
                    detail = "Pri pooblaščenem servisu po VIN preverite, ali so bili opravljeni ($names" +
                        (if (insights.recalls.size > 4) " …" else "") + "). Podrobnosti so v zavihku Težave.",
                    status = Status.CHECK,
                )
            }
        }
        if (km != null) {
            insights.issues
                .filter { it.key !in insights.dismissed }
                .filter { i ->
                    val from = i.kmFrom ?: return@filter false
                    val to = i.kmTo ?: (from + 40_000)
                    km in (from - 10_000)..to
                }
                .sortedWith(compareBy<KnownIssue> { severityRank(it.severity) }.thenByDescending { it.reports ?: 0 })
                .distinctBy { it.key } // the same fault from NHTSA and from the AI
                .take(5)
                .forEach { i ->
                    val range = if (i.kmTo != null && i.kmTo != i.kmFrom) "${fmtKm(i.kmFrom)} do ${fmtKm(i.kmTo)}" else "okoli ${fmtKm(i.kmFrom)}"
                    out += Reminder(
                        key = i.key,
                        title = "Znana težava: ${i.title}",
                        detail = "Pri tem modelu se pogosto pojavi pri $range (vir: ${i.source}). " +
                            "Ob naslednjem servisu naj preverijo.",
                        status = Status.CHECK,
                    )
                }
        }
        return out
    }

    private fun severityRank(s: String) = when (s.lowercase()) {
        "visoka", "high" -> 0
        "srednja", "medium" -> 1
        else -> 2
    }

    private fun intervalReminder(
        vehicle: Vehicle, category: Category, interval: IntervalSetting, records: List<ServiceRecord>,
        km: KmEstimate?, today: LocalDate, settings: ReminderSettings,
    ): Reminder {
        val last = lastDone(category, records)
        val intervalText = intervalText(interval)
        if (last == null) {
            // Never logged: only flag it when the car is already past the interval.
            val ageMonths = vehicle.firstRegistration?.let { ChronoUnit.MONTHS.between(it, today) }
            val pastKm = interval.km != null && km != null && km.km >= interval.km
            val pastAge = interval.months != null && ageMonths != null && ageMonths >= interval.months
            return Reminder(
                key = "interval-${category.name}", title = category.label, category = category,
                status = if (pastKm || pastAge) Status.CHECK else Status.UNKNOWN,
                detail = if (pastKm || pastAge) {
                    "Ni zapisa o menjavi, vozilo pa je že čez interval ($intervalText). Vnesite zadnjo menjavo ali preverite."
                } else "Ni zapisa. Interval: $intervalText.",
            )
        }
        val dueDate = interval.months?.let { last.date.plusMonths(it.toLong()) }
        val dueKm = if (interval.km != null && last.km != null) last.km + interval.km else null
        return dueReminder(
            key = "interval-${category.name}", title = category.label, category = category,
            dueDate = dueDate, dueKm = dueKm, lastDate = last.date, lastKm = last.km,
            km = km, today = today, settings = settings, extra = "Interval: $intervalText",
        )
    }

    /** Latest record that lists this kind of work (records are sorted newest first). */
    private fun lastDone(category: Category, records: List<ServiceRecord>): ServiceRecord? =
        records.firstOrNull { category in it.categories }

    private fun dueReminder(
        key: String, title: String, category: Category?, dueDate: LocalDate?, dueKm: Int?,
        lastDate: LocalDate?, lastKm: Int?, km: KmEstimate?, today: LocalDate, settings: ReminderSettings,
        extra: String?,
    ): Reminder {
        val daysLeft = dueDate?.let { ChronoUnit.DAYS.between(today, it) }
        val kmLeft = if (dueKm != null && km != null) dueKm - km.km else null
        val status = when {
            (daysLeft != null && daysLeft < 0) || (kmLeft != null && kmLeft < 0) -> Status.OVERDUE
            (daysLeft != null && daysLeft <= settings.soonDays) || (kmLeft != null && kmLeft <= settings.soonKm) -> Status.DUE_SOON
            daysLeft == null && kmLeft == null -> Status.UNKNOWN
            else -> Status.OK
        }
        // When the km limit will be reached first, show that projected day as the due date.
        val kmDate = dueKm?.let { km?.dateFor(it) }
        val effectiveDate = listOfNotNull(dueDate, kmDate).minOrNull()
        val parts = mutableListOf<String>()
        if (dueDate != null) parts += "do ${fmt(dueDate)} (${daysText(daysLeft!!)})"
        if (dueKm != null) {
            parts += "pri ${fmtKm(dueKm)}" + (kmLeft?.let { " (${kmLeftText(it)})" } ?: "")
            if (kmDate != null && (dueDate == null || kmDate.isBefore(dueDate))) parts += "glede na vožnjo okoli ${fmt(kmDate)}"
        }
        val lastText = lastDate?.let { "Zadnjič: ${fmt(it)}" + (lastKm?.let { k -> ", ${fmtKm(k)}" } ?: "") }
        return Reminder(
            key = key, title = title, category = category, status = status,
            detail = listOfNotNull(parts.joinToString(", ").ifBlank { null }, lastText, extra).joinToString("\n"),
            dueDate = effectiveDate, dueKm = dueKm, lastDate = lastDate, lastKm = lastKm,
        )
    }

    private fun dateReminder(
        key: String, title: String, date: LocalDate, today: LocalDate, settings: ReminderSettings, category: Category?,
    ): Reminder {
        val days = ChronoUnit.DAYS.between(today, date)
        val status = when {
            days < 0 -> Status.OVERDUE
            days <= settings.soonDays -> Status.DUE_SOON
            else -> Status.OK
        }
        return Reminder(key, title, "Poteče ${fmt(date)} (${daysText(days)})", status, category, dueDate = date)
    }

    /**
     * Slovenia: winter equipment is mandatory from 15 November to 15 March (in winter conditions).
     * Reminds from 15 October to fit winter tyres and from 15 March to switch back.
     */
    fun seasonalTyres(records: List<ServiceRecord>, today: LocalDate): Reminder? {
        val md = MonthDay.from(today)
        val lastWinter = records.firstOrNull { Category.TYRES_WINTER in it.categories }?.date
        val lastSummer = records.firstOrNull { Category.TYRES_SUMMER in it.categories }?.date
        val winterOn = lastWinter != null && (lastSummer == null || lastWinter.isAfter(lastSummer))

        val inWinterPrep = md >= MonthDay.of(10, 15) || md < MonthDay.of(3, 15)
        if (inWinterPrep && !winterOn) {
            val seasonStart = if (today.monthValue >= 10) today.year else today.year - 1
            val deadline = LocalDate.of(seasonStart, 11, 15)
            val status = when {
                lastWinter == null && lastSummer == null -> Status.CHECK // nothing logged yet: may already be fitted
                !today.isBefore(deadline) -> Status.OVERDUE
                else -> Status.DUE_SOON
            }
            return Reminder(
                key = "tyres-winter-$seasonStart", title = Category.TYRES_WINTER.label, category = Category.TYRES_WINTER,
                status = status, dueDate = deadline,
                detail = "Zimska oprema je obvezna od 15. 11. do 15. 3. (v zimskih razmerah)." +
                    (lastSummer?.let { " Zadnja menjava na letne: ${fmt(it)}." } ?: " Ni zapisa o menjavi."),
            )
        }
        val inSummerPrep = md >= MonthDay.of(3, 15) && md <= MonthDay.of(5, 15)
        if (inSummerPrep && winterOn) {
            return Reminder(
                key = "tyres-summer-${today.year}", title = Category.TYRES_SUMMER.label, category = Category.TYRES_SUMMER,
                status = Status.DUE_SOON, dueDate = LocalDate.of(today.year, 4, 30),
                detail = "Obdobje zimske opreme se je končalo 15. 3. Zimske pnevmatike se poleti hitreje obrabijo in slabše zavirajo." +
                    " Na zimske ste zamenjali ${fmt(lastWinter!!)}.",
            )
        }
        return null
    }

    fun intervalText(interval: IntervalSetting): String = listOfNotNull(
        interval.km?.let { fmtKm(it) },
        interval.months?.let { monthsText(it) },
    ).joinToString(" ali ") + if (interval.km != null && interval.months != null) " (kar prej nastopi)" else ""

    private fun monthsText(m: Int): String = when {
        m % 12 == 0 -> when (val y = m / 12) { 1 -> "1 leto"; 2 -> "2 leti"; 3, 4 -> "$y leta"; else -> "$y let" }
        else -> "$m mes."
    }

    private fun daysText(days: Long): String = when {
        days < 0 -> "pred ${-days} dnevi"
        days == 0L -> "danes"
        days == 1L -> "jutri"
        else -> "čez $days dni"
    }

    private fun kmLeftText(kmLeft: Int): String =
        if (kmLeft < 0) "${fmtKm(-kmLeft)} čez" else "še ${fmtKm(kmLeft)}"
}

fun fmt(date: LocalDate): String = "${date.dayOfMonth}. ${date.monthValue}. ${date.year}"

fun fmtKm(km: Int?): String {
    if (km == null) return "? km"
    val s = km.toString().reversed().chunked(3).joinToString(".").reversed()
    return "$s km"
}
