package com.muri.carlog.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt

/** One owner complaint filed with NHTSA. */
data class Complaint(
    val id: String,
    val date: LocalDate?,
    val components: List<String>,
    val summary: String,
    val crash: Boolean,
    val fire: Boolean,
    /** Odometer at failure, read from the owner's text (converted from miles), when stated. */
    val km: Int?,
)

/** What the free US safety databases returned for one model. */
data class SafetyReport(
    val recalls: List<Recall>,
    val issues: List<KnownIssue>,
    val notes: List<String>,
    val complaintCount: Int,
)

/**
 * Free databases of the US road safety agency (NHTSA), no key or sign-up:
 * recalls by make/model/year, and owner complaints, which we group into the faults owners
 * report most often and the mileage at which they report them.
 *
 * Coverage is the US market. Models sold there (VW Golf/Passat/Tiguan, Audi, BMW, Mercedes,
 * Toyota, Honda, Hyundai, Kia, Ford, Volvo, Mazda ...) share most parts and many campaigns with
 * the EU versions; models never sold in the US (Škoda, Renault, Peugeot, Opel, Dacia ...) have no data.
 */
object NhtsaSafety {
    private const val BASE = "https://api.nhtsa.gov"

    suspend fun check(make: String, model: String, year: Int): SafetyReport = withContext(Dispatchers.IO) {
        val notes = mutableListOf<String>()
        val nhtsaMake = usMake(make)
        var usedModel = model
        var recalls = emptyList<Recall>()
        var complaints = emptyList<Complaint>()
        var reached = false
        for (candidate in modelCandidates(model)) {
            val r = runCatching { get("/recalls/recallsByVehicle", nhtsaMake, candidate, year) }
            val c = runCatching { get("/complaints/complaintsByVehicle", nhtsaMake, candidate, year) }
            if (r.isFailure && c.isFailure) {
                notes += "NHTSA ni dosegljiva: ${r.exceptionOrNull()?.message ?: "napaka omrežja"}"
                break
            }
            reached = true
            recalls = r.getOrNull()?.let(::parseRecalls).orEmpty()
            complaints = c.getOrNull()?.let(::parseComplaints).orEmpty()
            usedModel = candidate
            if (recalls.isNotEmpty() || complaints.isNotEmpty()) break
        }
        if (reached) {
            if (recalls.isEmpty() && complaints.isEmpty()) {
                notes += "NHTSA (ZDA) nima podatkov za $make $model $year. Model verjetno ni bil prodajan v ZDA " +
                    "ali ima tam drugo ime."
            } else {
                notes += "NHTSA (ZDA), $nhtsaMake $usedModel $year: ${recalls.size} odpoklicev, ${complaints.size} pritožb lastnikov. " +
                    "Podatki so za ameriško različico; evropska ima lahko drug motor in druge akcije."
            }
        }
        SafetyReport(recalls, summarize(complaints), notes, complaints.size)
    }

    private fun get(path: String, make: String, model: String, year: Int): String {
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        val url = URI("$BASE$path?make=${enc(make)}&model=${enc(model)}&modelYear=$year").toURL()
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            // The API answers "no results" with 400 for unknown model names.
            if (code == 400 || code == 404) return "{}"
            if (code != 200) error("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    // --- Parsing ---------------------------------------------------------------------

    fun parseRecalls(text: String): List<Recall> = results(text).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val id = o.s("NHTSACampaignNumber").ifBlank { o.s("campaignNumber") }
        val summary = o.s("Summary")
        if (id.isBlank() && summary.isBlank()) return@mapNotNull null
        Recall(
            id = id.ifBlank { o.s("Component").ifBlank { "Odpoklic" } },
            date = parseDate(o.s("ReportReceivedDate"), dayFirst = true),
            component = o.s("Component"),
            summary = summary,
            consequence = o.s("Consequence"),
            remedy = o.s("Remedy"),
            source = "NHTSA (ZDA)",
            url = if (id.isNotBlank()) "https://www.nhtsa.gov/recalls?nhtsaId=$id" else "",
        )
    }.distinctBy { it.id }.sortedByDescending { it.date ?: LocalDate.MIN }

    fun parseComplaints(text: String): List<Complaint> = results(text).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val summary = o.s("summary")
        val comps = when (val c = o.get("components")) {
            is JsonArray -> c.mapNotNull { (it as? JsonPrimitive)?.content }
            is JsonPrimitive -> c.content.split(",")
            else -> emptyList()
        }.map { it.trim() }.filter { it.isNotBlank() && it != "null" }
        Complaint(
            id = o.s("odiNumber"),
            date = parseDate(o.s("dateOfIncident"), dayFirst = false) ?: parseDate(o.s("dateComplaintFiled"), dayFirst = false),
            components = comps,
            summary = summary,
            crash = o.s("crash").equals("true", true) || o.s("crash").equals("Y", true),
            fire = o.s("fire").equals("true", true) || o.s("fire").equals("Y", true),
            km = mileageKm(summary),
        )
    }.distinctBy { it.id.ifBlank { it.summary } }

    /** The `results` array; key casing differs between NHTSA endpoints. */
    private fun results(text: String): List<JsonElement> {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return emptyList()
        if (root is JsonArray) return root
        val o = root as? JsonObject ?: return emptyList()
        return (o.entries.firstOrNull { it.key.equals("results", true) }?.value as? JsonArray).orEmpty()
    }

    /** Accepts ISO dates, "/Date(ms)/" and d/m/y or m/d/y (which one by [dayFirst] when ambiguous). */
    fun parseDate(raw: String, dayFirst: Boolean): LocalDate? {
        if (raw.isBlank()) return null
        Regex("""/Date\((-?\d+)""").find(raw)?.let { m ->
            return Instant.ofEpochMilli(m.groupValues[1].toLong()).atZone(ZoneOffset.UTC).toLocalDate()
        }
        Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(raw)?.let { m ->
            return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})""").find(raw)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val y = m.groupValues[3].toInt()
            val (day, month) = when {
                a > 12 -> a to b
                b > 12 -> b to a
                dayFirst -> a to b
                else -> b to a
            }
            return runCatching { LocalDate.of(y, month, day) }.getOrNull()
        }
        Regex("""^(\d{4})(\d{2})(\d{2})$""").find(raw)?.let { m ->
            return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        return null
    }

    private val MILEAGE_STATED = Regex(
        """(?i)MILEAGE\s+(?:WAS|IS|OF|AT|:)?\s*(?:APPROXIMATELY|APPROX\.?|ABOUT|AROUND)?\s*(\d{1,3}(?:,\d{3})+|\d{3,6})""",
    )
    private val MILES = Regex("""(?i)(\d{1,3}(?:,\d{3})+|\d{3,6})\s*(?:MILES|MI\b)""")
    private val K_MILES = Regex("""(?i)\b(\d{1,3})\s?K\s*(?:MILES|MI\b)""")

    /**
     * Odometer at failure from an owner's text: "THE FAILURE MILEAGE WAS 45,000", "AT 62000 MILES",
     * "80K MILES". Short distances ("DROVE 5 MILES") are ignored. Returns km rounded to 1000.
     */
    fun mileageKm(text: String): Int? {
        fun num(s: String) = s.replace(",", "").toIntOrNull()
        val miles = MILEAGE_STATED.find(text)?.groupValues?.get(1)?.let(::num)
            ?: (MILES.findAll(text).mapNotNull { num(it.groupValues[1]) } +
                K_MILES.findAll(text).mapNotNull { num(it.groupValues[1])?.times(1000) })
                .filter { it in 500..400_000 }.maxOrNull()
        val valid = miles?.takeIf { it in 500..400_000 } ?: return null
        return ((valid * 1.609344) / 1000).roundToInt() * 1000
    }

    // --- Grouping complaints into known faults ------------------------------------------

    /** A recognisable fault in owner complaints: English search terms, Slovenian name. */
    private class Term(val title: String, val component: String, vararg words: String) {
        val regex = Regex("(?i)\\b(" + words.joinToString("|") + ")\\b")
    }

    private val TERMS = listOf(
        Term("Veriga ali jermen razvoda", "Motor", "TIMING CHAIN", "TIMING BELT", "CHAIN TENSIONERS?", "CAM ?CHAIN"),
        Term("Vodna črpalka / termostat", "Hlajenje", "WATER PUMP", "THERMOSTAT(?: HOUSING)?"),
        Term("Puščanje hladilne tekočine", "Hlajenje", "COOLANT LEAKS?", "LEAKING COOLANT", "LOSING COOLANT", "COOLANT LOSS"),
        Term("Turbopuhalo", "Motor", "TURBO(?:CHARGER)?", "WASTEGATE"),
        Term("Poraba olja", "Motor", "OIL CONSUMPTION", "BURNING OIL", "CONSUMING OIL"),
        Term("Puščanje olja", "Motor", "OIL LEAKS?", "LEAKING OIL"),
        Term("Vžigalne tuljave / svečke", "Motor", "IGNITION COILS?", "COIL PACKS?", "SPARK PLUGS?"),
        Term("Vbrizgalne šobe", "Gorivo", "INJECTORS?"),
        Term("Visokotlačna črpalka goriva", "Gorivo", "HIGH PRESSURE FUEL PUMP", "HPFP", "FUEL PUMP"),
        Term("Ventil EGR", "Izpuh", "EGR"),
        Term("Filter trdih delcev (DPF)", "Izpuh", "DPF", "PARTICULATE FILTER"),
        Term("AdBlue / SCR", "Izpuh", "ADBLUE", "DEF SYSTEM", "DEF HEATER", "DIESEL EXHAUST FLUID", "SCR"),
        Term("Katalizator / lambda sonda", "Izpuh", "CATALYTIC CONVERTERS?", "O2 SENSORS?", "OXYGEN SENSORS?"),
        Term("Zaganjanje / ugašanje motorja", "Motor", "STALL(?:ED|S|ING)?", "WILL NOT START", "WOULD NOT START", "NO START"),
        Term("Izguba moči (zasilni način)", "Motor", "LIMP MODE", "LOSS OF POWER", "LOST POWER", "REDUCED POWER"),
        Term("Menjalnik DSG / mehatronika", "Menjalnik", "DSG", "MECHATRONIC", "DUAL CLUTCH", "DCT"),
        Term("Avtomatski menjalnik", "Menjalnik", "AUTOMATIC TRANSMISSION", "TRANSMISSION SLIP\\w*", "HARSH SHIFT\\w*", "SHIFTING HARD", "JERK\\w*"),
        Term("Sklopka / dvomasni vztrajnik", "Menjalnik", "CLUTCH(?:ES)?", "FLYWHEEL"),
        Term("Akumulator / polnjenje", "Elektrika", "BATTERY", "BATTERIES", "ALTERNATOR"),
        Term("Elektronika / opozorilne lučke", "Elektrika", "WARNING LIGHTS?", "ELECTRICAL", "CHECK ENGINE"),
        Term("Infozabavni sistem / zaslon", "Elektrika", "INFOTAINMENT", "TOUCH ?SCREEN", "RADIO", "BLUETOOTH"),
        Term("Vzvratna kamera", "Elektrika", "REAR ?VIEW CAMERA", "BACKUP CAMERA", "BACK-UP CAMERA"),
        Term("Zavore", "Zavore", "BRAKE PEDAL", "BRAKES? FAIL\\w*", "ABS", "BRAKE BOOSTER", "VACUUM PUMP"),
        Term("Električna ročna zavora", "Zavore", "PARKING BRAKE", "EPB"),
        Term("Servo volan", "Krmiljenje", "POWER STEERING", "STEERING ASSIST", "STEERING RACK"),
        Term("Podvozje / blažilniki", "Podvozje", "SUSPENSION", "STRUTS?", "SHOCK ABSORBERS?", "CONTROL ARMS?", "COIL SPRINGS?"),
        Term("Pogonske gredi / ležaji", "Podvozje", "WHEEL BEARINGS?", "CV JOINTS?", "DRIVE ?SHAFTS?", "AXLES?"),
        Term("Zračne blazine", "Varnost", "AIR ?BAGS?"),
        Term("Varnostni pasovi", "Varnost", "SEAT ?BELTS?"),
        Term("Sistem za preprečevanje trkov", "Varnost", "FORWARD COLLISION", "AUTOMATIC EMERGENCY BRAK\\w*", "PHANTOM BRAK\\w*", "FRONT ASSIST"),
        Term("Klima naprava", "Udobje", "AIR CONDITION\\w*", "A/C", "AC COMPRESSOR", "HVAC"),
        Term("Vdor vode / puščanje", "Karoserija", "WATER LEAKS?", "SUNROOF", "WATER IN"),
        Term("Luči", "Elektrika", "HEADLIGHTS?", "HEADLAMPS?", "TAIL ?LIGHTS?", "BULBS?"),
        Term("Ključavnice / vrata", "Karoserija", "DOOR LOCKS?", "DOOR HANDLES?", "LATCH(?:ES)?", "KEY FOBS?"),
        Term("Brisalci / vidljivost", "Karoserija", "WIPERS?", "WINDSHIELD"),
    )

    /** Owner complaints grouped by fault, with the typical km range (middle half of stated readings). */
    fun summarize(complaints: List<Complaint>): List<KnownIssue> {
        if (complaints.isEmpty()) return emptyList()
        val issues = TERMS.mapNotNull { term ->
            val hits = complaints.filter { term.regex.containsMatchIn(it.summary) }
            if (hits.size < 2) return@mapNotNull null
            val kms = hits.mapNotNull { it.km }.sorted()
            val crashes = hits.count { it.crash }
            val fires = hits.count { it.fire }
            KnownIssue(
                title = term.title,
                component = term.component,
                kmFrom = kms.takeIf { it.size >= 2 }?.let { percentile(it, 0.25) },
                kmTo = kms.takeIf { it.size >= 2 }?.let { percentile(it, 0.75) },
                reports = hits.size,
                severity = when {
                    fires > 0 || crashes > 0 -> "visoka"
                    hits.size >= 10 -> "srednja"
                    else -> "nizka"
                },
                description = buildString {
                    append("${hits.size} pritožb lastnikov")
                    if (kms.isNotEmpty()) append(", km navedenih v ${kms.size}")
                    if (crashes > 0) append(", $crashes s trkom")
                    if (fires > 0) append(", $fires s požarom")
                    append(".")
                    hits.maxByOrNull { it.summary.length.coerceAtMost(400) }?.summary?.let {
                        append(" Primer: \"").append(it.take(220).trim()).append(if (it.length > 220) "…\"" else "\"")
                    }
                },
                source = "NHTSA pritožbe (ZDA)",
            )
        }
        // Components with many complaints that no term covers, so nothing big goes missing.
        val covered = issues.flatMap { i -> complaints.filter { c -> TERMS.first { it.title == i.title }.regex.containsMatchIn(c.summary) } }.toSet()
        val byComponent = complaints.filter { it !in covered }
            .flatMap { c -> c.components.map { componentName(it) to c } }
            .groupBy({ it.first }, { it.second })
            .filter { it.value.size >= 3 && it.key != "Drugo" }
            .map { (name, hits) ->
                val kms = hits.mapNotNull { it.km }.sorted()
                KnownIssue(
                    title = "$name (druge težave)",
                    component = name,
                    kmFrom = kms.takeIf { it.size >= 2 }?.let { percentile(it, 0.25) },
                    kmTo = kms.takeIf { it.size >= 2 }?.let { percentile(it, 0.75) },
                    reports = hits.size,
                    severity = if (hits.any { it.crash || it.fire }) "visoka" else "nizka",
                    description = "${hits.size} pritožb lastnikov v skupini \"$name\".",
                    source = "NHTSA pritožbe (ZDA)",
                )
            }
        return (issues + byComponent).sortedByDescending { it.reports ?: 0 }
    }

    private fun percentile(sorted: List<Int>, p: Double): Int {
        val index = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.size - 1)
        return (sorted[index] / 1000.0).roundToInt() * 1000
    }

    /** Slovenian name for an NHTSA component path such as "POWER TRAIN:AUTOMATIC TRANSMISSION". */
    fun componentName(raw: String): String {
        val top = raw.substringBefore(':').trim().uppercase()
        return COMPONENTS.entries.firstOrNull { top.startsWith(it.key) }?.value ?: top.lowercase().replaceFirstChar { it.uppercase() }
    }

    private val COMPONENTS = linkedMapOf(
        "ENGINE AND ENGINE COOLING" to "Motor in hlajenje", "ENGINE" to "Motor", "POWER TRAIN" to "Pogon in menjalnik",
        "ELECTRICAL" to "Elektrika", "AIR BAG" to "Zračne blazine", "STEERING" to "Krmiljenje",
        "SERVICE BRAKES" to "Zavore", "PARKING BRAKE" to "Ročna zavora", "SUSPENSION" to "Podvozje",
        "FUEL/PROPULSION" to "Gorivni sistem", "FUEL SYSTEM" to "Gorivni sistem", "HYBRID PROPULSION" to "Hibridni pogon",
        "EXTERIOR LIGHTING" to "Zunanje luči", "VISIBILITY" to "Vidljivost", "SEAT BELTS" to "Varnostni pasovi",
        "SEATS" to "Sedeži", "STRUCTURE" to "Karoserija", "WHEELS" to "Platišča", "TIRES" to "Pnevmatike",
        "VEHICLE SPEED CONTROL" to "Tempomat", "BACK OVER PREVENTION" to "Vzvratna kamera",
        "FORWARD COLLISION" to "Preprečevanje trkov", "LANE DEPARTURE" to "Ohranjanje pasu",
        "ELECTRONIC STABILITY" to "ESP", "LATCHES" to "Ključavnice in vrata", "EQUIPMENT" to "Oprema",
        "COMMUNICATION" to "Komunikacija", "UNKNOWN OR OTHER" to "Drugo",
    )

    // --- Names -------------------------------------------------------------------------

    /** Model names to try: the full name, then the first word ("Golf Variant" -> "Golf"). */
    fun modelCandidates(model: String): List<String> {
        val clean = model.trim().replace(Regex("\\s+"), " ")
        return listOf(clean, clean.substringBefore(' '), clean.replace(" ", "-"))
            .filter { it.isNotBlank() }.distinct()
    }

    /** NHTSA make names for makers we label differently. */
    fun usMake(make: String): String {
        val m = make.substringBefore(" (").trim()
        return when (m.lowercase()) {
            "mercedes", "mercedes benz" -> "Mercedes-Benz"
            "vw" -> "Volkswagen"
            "seat / cupra" -> "Seat"
            "citroën" -> "Citroen"
            "škoda" -> "Skoda"
            else -> m
        }
    }

    private fun JsonObject.s(key: String): String {
        val v = this[key] ?: entries.firstOrNull { it.key.equals(key, true) }?.value
        return (v as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()?.takeIf { it != "null" }.orEmpty()
    }
}
