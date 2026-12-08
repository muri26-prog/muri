package com.muri.carlog.core

import java.time.LocalDate

/** What can be read from a VIN without any network access. */
data class VinInfo(
    val vin: String,
    val valid: Boolean,
    val problems: List<String>,
    val manufacturer: String?,
    val country: String?,
    val region: String?,
    /** Possible model years from character 10. Not every European maker encodes the year there. */
    val modelYearGuess: Int?,
    /** null when the check digit (character 9) is not a digit/X: normal for most European cars. */
    val checkDigitOk: Boolean?,
) {
    fun summary(): String = buildString {
        append(manufacturer ?: "Neznan proizvajalec")
        country?.let { append(" · ").append(it) }
        modelYearGuess?.let { append(" · letnik verjetno ").append(it) }
    }

    /** European makers are not required to put the model year in character 10 (Ford EU, older Mercedes, ...). */
    val yearUncertain: Boolean get() = region == "Evropa" && modelYearGuess != null
}

/**
 * Offline VIN (ISO 3779) decoder: structure check, manufacturer from the WMI (first 3 chars),
 * probable model year and the North American check digit. The exact model, engine and trim are
 * not encoded in a standard way, so those come from the registration document or Claude.
 */
object VinDecoder {
    private val ALLOWED = Regex("^[A-HJ-NPR-Z0-9]{17}$")

    fun normalize(raw: String): String =
        raw.uppercase().filter { it.isLetterOrDigit() }
            // I, O and Q are never used in a VIN; on photos and stickers they are 1 and 0.
            .replace('O', '0').replace('Q', '0').replace('I', '1')

    fun decode(raw: String, today: LocalDate = LocalDate.now()): VinInfo {
        val vin = normalize(raw)
        val problems = mutableListOf<String>()
        if (vin.length != 17) problems += "VIN mora imeti 17 znakov (ima ${vin.length})."
        if (vin.length == 17 && !ALLOWED.matches(vin)) problems += "VIN vsebuje nedovoljene znake."
        val wmi = vin.take(3)
        val maker = WMI[wmi] ?: WMI[vin.take(2)]
        val checkOk = if (vin.length == 17) checkDigit(vin)?.let { it == vin[8] } else null
        return VinInfo(
            vin = vin,
            valid = problems.isEmpty(),
            problems = problems,
            manufacturer = maker?.first,
            country = maker?.second ?: country(vin),
            region = region(vin.firstOrNull()),
            modelYearGuess = if (vin.length >= 10) modelYear(vin[9], today.year + 1) else null,
            checkDigitOk = checkOk,
        )
    }

    /** Expected check digit, or null if the VIN uses position 9 for something else (most EU makers). */
    fun checkDigit(vin: String): Char? {
        if (vin.length != 17) return null
        val actual = vin[8]
        if (!actual.isDigit() && actual != 'X') return null
        var sum = 0
        for (i in vin.indices) {
            val value = transliterate(vin[i]) ?: return null
            sum += value * WEIGHTS[i]
        }
        val rem = sum % 11
        return if (rem == 10) 'X' else ('0' + rem)
    }

    /** The latest year matching character 10 that is not in the future (the code repeats every 30 years). */
    fun modelYear(code: Char, maxYear: Int): Int? {
        val index = YEAR_CODES.indexOf(code)
        if (index < 0) return null
        var year = 1980 + index
        while (year + 30 <= maxYear) year += 30
        return year
    }

    private fun transliterate(c: Char): Int? = when (c) {
        in '0'..'9' -> c - '0'
        'A', 'J' -> 1; 'B', 'K', 'S' -> 2; 'C', 'L', 'T' -> 3; 'D', 'M', 'U' -> 4
        'E', 'N', 'V' -> 5; 'F', 'W' -> 6; 'G', 'P', 'X' -> 7; 'H', 'Y' -> 8; 'R', 'Z' -> 9
        else -> null
    }

    private val WEIGHTS = intArrayOf(8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2)
    private const val YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789"

    private fun region(c: Char?): String? = when (c) {
        null -> null
        in 'A'..'H' -> "Afrika"
        in 'J'..'R' -> "Azija"
        in 'S'..'Z' -> "Evropa"
        in '1'..'5' -> "Severna Amerika"
        '6', '7' -> "Oceanija"
        '8', '9' -> "Južna Amerika"
        else -> null
    }

    private fun country(vin: String): String? = when {
        vin.startsWith("W") -> "Nemčija"
        vin.startsWith("Z") -> "Italija"
        vin.startsWith("Y") -> "Švedska / Finska"
        vin.length >= 2 && vin[0] == 'V' && vin[1] in 'F'..'R' -> "Francija"
        vin.length >= 2 && vin[0] == 'V' && vin[1] in 'S'..'W' -> "Španija"
        vin.startsWith("TM") || vin.startsWith("TN") -> "Češka"
        vin.startsWith("TR") -> "Madžarska"
        vin.startsWith("S") -> "Velika Britanija"
        vin.startsWith("J") -> "Japonska"
        vin.startsWith("K") -> "Južna Koreja"
        vin.startsWith("L") -> "Kitajska"
        vin.startsWith("1") || vin.startsWith("4") || vin.startsWith("5") -> "ZDA"
        vin.startsWith("2") -> "Kanada"
        vin.startsWith("3") -> "Mehika"
        else -> null
    }

    /** World manufacturer identifiers common on European roads. Key: 3 chars (or 2 as a fallback). */
    private val WMI: Map<String, Pair<String, String?>> = mapOf(
        "WVW" to ("Volkswagen" to "Nemčija"), "WVG" to ("Volkswagen (SUV)" to "Nemčija"),
        "WV1" to ("Volkswagen gospodarska vozila" to "Nemčija"), "WV2" to ("Volkswagen gospodarska vozila" to "Nemčija"),
        "WAU" to ("Audi" to "Nemčija"), "WA1" to ("Audi (SUV)" to "Nemčija"), "TRU" to ("Audi" to "Madžarska"),
        "WUA" to ("Audi Sport" to "Nemčija"),
        "WBA" to ("BMW" to "Nemčija"), "WBS" to ("BMW M" to "Nemčija"), "WBY" to ("BMW i" to "Nemčija"),
        "WBX" to ("BMW (SUV)" to null), "WMW" to ("MINI" to null), "WB1" to ("BMW Motorrad" to "Nemčija"),
        "WDB" to ("Mercedes-Benz" to "Nemčija"), "WDD" to ("Mercedes-Benz" to "Nemčija"),
        "WDC" to ("Mercedes-Benz (SUV)" to "Nemčija"), "WDF" to ("Mercedes-Benz gospodarska vozila" to null),
        "W1K" to ("Mercedes-Benz" to "Nemčija"), "W1N" to ("Mercedes-Benz (SUV)" to "Nemčija"),
        "W1V" to ("Mercedes-Benz gospodarska vozila" to null), "WME" to ("smart" to null),
        "WP0" to ("Porsche" to "Nemčija"), "WP1" to ("Porsche (SUV)" to "Nemčija"),
        "W0L" to ("Opel" to "Nemčija"), "W0V" to ("Opel" to "Nemčija"), "VXK" to ("Opel" to "Francija"),
        "WF0" to ("Ford" to "Nemčija"), "WF1" to ("Ford" to "Nemčija"),
        "TMB" to ("Škoda" to "Češka"), "TMP" to ("Škoda" to "Češka"),
        "VSS" to ("SEAT / Cupra" to "Španija"), "VWV" to ("Volkswagen" to "Španija"),
        "VF1" to ("Renault" to "Francija"), "VF2" to ("Renault" to "Francija"), "VF6" to ("Renault Trucks" to "Francija"),
        "UU1" to ("Dacia" to "Romunija"), "UU3" to ("Dacia" to "Romunija"),
        "VF3" to ("Peugeot" to "Francija"), "VR3" to ("Peugeot" to "Francija"),
        "VF7" to ("Citroën" to "Francija"), "VR7" to ("Citroën" to "Francija"), "VR1" to ("DS" to "Francija"),
        "ZFA" to ("Fiat" to "Italija"), "ZFF" to ("Ferrari" to "Italija"), "ZAR" to ("Alfa Romeo" to "Italija"),
        "ZLA" to ("Lancia" to "Italija"), "ZAC" to ("Jeep / Fiat" to "Italija"), "ZHW" to ("Lamborghini" to "Italija"),
        "ZAM" to ("Maserati" to "Italija"),
        "YV1" to ("Volvo" to "Švedska"), "YV4" to ("Volvo (SUV)" to "Švedska"), "LVY" to ("Volvo" to "Kitajska"),
        "YS3" to ("Saab" to "Švedska"), "YK1" to ("Saab" to "Finska"),
        "SAL" to ("Land Rover" to "Velika Britanija"), "SAJ" to ("Jaguar" to "Velika Britanija"),
        "SCC" to ("Lotus" to "Velika Britanija"), "SCF" to ("Aston Martin" to "Velika Britanija"),
        "SB1" to ("Toyota" to "Velika Britanija"), "VNK" to ("Toyota" to "Francija"), "NMT" to ("Toyota" to "Turčija"),
        "JTD" to ("Toyota" to "Japonska"), "JTE" to ("Toyota" to "Japonska"), "JTN" to ("Toyota" to "Japonska"),
        "JTM" to ("Toyota (SUV)" to "Japonska"), "JTH" to ("Lexus" to "Japonska"), "JT" to ("Toyota" to "Japonska"),
        "JHM" to ("Honda" to "Japonska"), "SHH" to ("Honda" to "Velika Britanija"), "SHS" to ("Honda" to "Velika Britanija"),
        "JN1" to ("Nissan" to "Japonska"), "SJN" to ("Nissan" to "Velika Britanija"), "VSK" to ("Nissan" to "Španija"),
        "JMZ" to ("Mazda" to "Japonska"), "JM1" to ("Mazda" to "Japonska"),
        "JMB" to ("Mitsubishi" to "Japonska"), "JMY" to ("Mitsubishi" to "Japonska"), "JA4" to ("Mitsubishi" to "Japonska"),
        "JSA" to ("Suzuki" to "Japonska"), "JS2" to ("Suzuki" to "Japonska"), "TSM" to ("Suzuki" to "Madžarska"),
        "JF1" to ("Subaru" to "Japonska"), "JF2" to ("Subaru" to "Japonska"),
        "KMH" to ("Hyundai" to "Južna Koreja"), "TMA" to ("Hyundai" to "Češka"), "NLH" to ("Hyundai" to "Turčija"),
        "MAL" to ("Hyundai" to "Indija"),
        "KNA" to ("Kia" to "Južna Koreja"), "KNE" to ("Kia" to "Južna Koreja"), "U5Y" to ("Kia" to "Slovaška"),
        "U6Y" to ("Kia" to "Slovaška"),
        "KL1" to ("Chevrolet" to "Južna Koreja"), "KLA" to ("Chevrolet / Daewoo" to "Južna Koreja"),
        "KPT" to ("SsangYong / KGM" to "Južna Koreja"),
        "5YJ" to ("Tesla" to "ZDA"), "7SA" to ("Tesla" to "ZDA"), "LRW" to ("Tesla" to "Kitajska"), "XP7" to ("Tesla" to "Nemčija"),
        "LSJ" to ("MG (SAIC)" to "Kitajska"), "LGX" to ("BYD" to "Kitajska"), "LC0" to ("BYD" to "Kitajska"),
        "1C4" to ("Jeep / Chrysler" to "ZDA"), "1FA" to ("Ford" to "ZDA"), "1G1" to ("Chevrolet" to "ZDA"),
        "VBK" to ("KTM" to "Avstrija"), "ZD4" to ("Aprilia" to "Italija"), "ZAP" to ("Piaggio / Vespa" to "Italija"),
    )
}
