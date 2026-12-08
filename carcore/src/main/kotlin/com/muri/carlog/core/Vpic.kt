package com.muri.carlog.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.HttpURLConnection
import java.net.URI

/** Result of an online VIN lookup: the vehicle data found, or why nothing was found. */
data class VinLookup(val info: VehicleInfo?, val message: String)

/**
 * Free online VIN decoder of the US road safety agency (NHTSA vPIC). No key, no sign-up.
 * Its data comes from manufacturers selling in the US, so many European-market VINs
 * (Ford Europe, Škoda, Renault, Peugeot, Opel ...) return only the maker or nothing.
 */
object VpicClient {
    private const val BASE = "https://vpic.nhtsa.dot.gov/api/vehicles/DecodeVinValues/"

    suspend fun lookup(vin: String): VinLookup = withContext(Dispatchers.IO) {
        val url = URI("$BASE$vin?format=json").toURL()
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode != 200) return@withContext VinLookup(null, "Spletna baza VIN ni dosegljiva (HTTP ${conn.responseCode}).")
            parse(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    fun parse(text: String): VinLookup {
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        val r = (root?.get("Results") as? JsonArray)?.firstOrNull() as? JsonObject
            ?: return VinLookup(null, "Spletna baza VIN je vrnila nepričakovan odgovor.")

        val make = r.s("Make").titleCase()
        val model = r.s("Model")
        if (make.isBlank() && model.isBlank()) {
            return VinLookup(null, "Spletna baza (NHTSA) tega VIN-a ne pozna. Pogosto pri vozilih za evropski trg.")
        }
        val kw = r.s("EngineKW").toDoubleOrNull()?.toInt()
            ?: r.s("EngineHP").toDoubleOrNull()?.let { (it * 0.7457).toInt() }
        val ccm = r.s("DisplacementCC").toDoubleOrNull()?.toInt()
            ?: r.s("DisplacementL").toDoubleOrNull()?.let { (it * 1000).toInt() }
        val engine = listOfNotNull(
            r.s("DisplacementL").toDoubleOrNull()?.let { "%.1f".format(java.util.Locale.ROOT, it) },
            r.s("EngineConfiguration").ifBlank { null }?.let { cfg -> r.s("EngineCylinders").ifBlank { null }?.let { "$cfg $it" } ?: cfg },
            kw?.let { "$it kW" },
        ).joinToString(" ")
        val transmission = listOf(r.s("TransmissionStyle"), r.s("TransmissionSpeeds").ifBlank { null }?.let { "$it-stopenjski" }.orEmpty())
            .filter { it.isNotBlank() }.joinToString(", ")
        val info = VehicleInfo(
            make = make,
            model = model,
            variant = listOf(r.s("Series"), r.s("Trim"), r.s("BodyClass")).filter { it.isNotBlank() }.joinToString(" · "),
            year = r.s("ModelYear").toIntOrNull(),
            engine = engine,
            engineCode = r.s("EngineModel"),
            fuel = fuel(r.s("FuelTypePrimary")),
            powerKw = kw,
            displacementCcm = ccm,
            transmission = transmission,
            notes = "Vir: NHTSA vPIC (brezplačna spletna baza)." +
                r.s("PlantCountry").ifBlank { null }?.let { " Tovarna: ${it.titleCase()}." }.orEmpty(),
        )
        val found = listOf(info.make, info.model, info.year?.toString(), info.engine).count { !it.isNullOrBlank() }
        return VinLookup(info, if (found >= 3) "Najdeno v spletni bazi NHTSA." else "Spletna baza NHTSA pozna le del podatkov.")
    }

    private fun fuel(value: String): String = when {
        value.isBlank() -> ""
        value.contains("Diesel", true) -> "dizel"
        value.contains("Gasoline", true) -> "bencin"
        value.contains("Electric", true) -> "elektrika"
        value.contains("Hybrid", true) -> "hibrid"
        else -> value
    }

    private fun String.titleCase(): String =
        lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }.let {
            if (this.length <= 3) this else it // keep short acronyms such as BMW, MG
        }

    private fun JsonObject.s(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()
            ?.takeIf { it.isNotEmpty() && it != "null" && it != "Not Applicable" }.orEmpty()
}
