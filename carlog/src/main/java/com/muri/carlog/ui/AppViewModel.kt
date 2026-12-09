package com.muri.carlog.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.muri.carlog.core.AppData
import com.muri.carlog.core.CarAi
import com.muri.carlog.core.Category
import com.muri.carlog.core.IntervalSetting
import com.muri.carlog.core.ReminderEngine
import com.muri.carlog.core.ReminderSettings
import com.muri.carlog.core.ScanResult
import com.muri.carlog.core.ScheduleResearch
import com.muri.carlog.core.ServiceRecord
import com.muri.carlog.core.Vehicle
import com.muri.carlog.core.NhtsaSafety
import com.muri.carlog.core.OcrParser
import com.muri.carlog.core.SafetyReport
import com.muri.carlog.core.VehicleInsights
import com.muri.carlog.core.fmt
import com.muri.carlog.core.VinDecoder
import com.muri.carlog.core.VinLookup
import com.muri.carlog.core.VpicClient
import com.muri.carlog.notify.ReminderWorker
import com.muri.carlog.ocr.OcrReader
import com.muri.carlog.storage.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

sealed interface Screen {
    data object Vehicles : Screen
    data class VehicleEdit(val vehicleId: String?) : Screen
    data class VehicleDetail(val vehicleId: String) : Screen
    data class Scan(val vehicleId: String) : Screen
    data class RecordEdit(val vehicleId: String, val recordId: String?) : Screen
    data class RecordDetail(val recordId: String) : Screen
    data class Intervals(val vehicleId: String) : Screen
    data object Settings : Screen
}

/** What the vehicle editor is working on, including Claude's read-out of a document or VIN. */
data class VehicleDraft(val vehicle: Vehicle, val isNew: Boolean, val aiNote: String? = null)

/** A service record being entered by hand or reviewed after a scan. */
data class RecordDraft(
    val record: ServiceRecord,
    val isNew: Boolean,
    val pages: List<File> = emptyList(),
    val scan: ScanResult? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val store = Store(app)
    private val ocr by lazy { OcrReader(app) }
    private val history = ArrayDeque<Screen>()
    private var job: Job? = null

    var data by mutableStateOf(store.load())
        private set
    var screen by mutableStateOf<Screen>(Screen.Vehicles)
        private set
    var apiKey by mutableStateOf(store.apiKey)
        private set
    var model by mutableStateOf(store.model)
        private set
    var provider by mutableStateOf(store.provider)
        private set
    var openAiKey by mutableStateOf(store.openAiKey)
        private set
    var openAiModel by mutableStateOf(store.openAiModel)
        private set

    /** Progress text while Claude works; null when idle. */
    var busy by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)

    var vehicleDraft by mutableStateOf<VehicleDraft?>(null)
        private set
    var recordDraft by mutableStateOf<RecordDraft?>(null)
        private set
    /** Pages collected on the scan screen before Claude reads them. */
    var pages by mutableStateOf<List<File>>(emptyList())
        private set

    val usesOpenAi: Boolean get() = provider == "openai"
    val hasAi: Boolean get() = if (usesOpenAi) openAiKey.isNotBlank() else apiKey.isNotBlank()
    /** Name of the selected AI, for buttons and progress messages. */
    val aiName: String get() = if (usesOpenAi) "ChatGPT" else "Claude"

    private fun newAi(): CarAi = if (usesOpenAi) CarAi.openAi(openAiKey, openAiModel) else CarAi.anthropic(apiKey, model)
    val reminderSettings: ReminderSettings get() = ReminderSettings(store.soonDays, store.soonKm)

    // --- Navigation ------------------------------------------------------------------

    fun open(target: Screen) {
        history.addLast(screen)
        screen = target
    }

    fun back() {
        if (busy != null) cancelWork()
        screen = history.removeLastOrNull() ?: Screen.Vehicles
    }

    private fun replace(target: Screen) {
        screen = target
    }

    fun vehicle(id: String): Vehicle? = data.vehicles.firstOrNull { it.id == id }
    fun record(id: String): ServiceRecord? = data.records.firstOrNull { it.id == id }
    fun records(vehicleId: String): List<ServiceRecord> = data.recordsFor(vehicleId)
    fun reminders(vehicle: Vehicle) = ReminderEngine.reminders(vehicle, data.records, LocalDate.now(), reminderSettings)

    private fun commit(newData: AppData) {
        data = newData
        store.save(newData)
    }

    // --- Vehicles --------------------------------------------------------------------

    fun startVehicleEdit(vehicleId: String?) {
        val existing = vehicleId?.let(::vehicle)
        vehicleDraft = VehicleDraft(existing ?: Vehicle(), isNew = existing == null)
        open(Screen.VehicleEdit(vehicleId))
    }

    fun updateVehicleDraft(change: (Vehicle) -> Vehicle) {
        vehicleDraft = vehicleDraft?.let { it.copy(vehicle = change(it.vehicle)) }
    }

    fun saveVehicle() {
        val draft = vehicleDraft ?: return
        var v = draft.vehicle.copy(vin = VinDecoder.normalize(draft.vehicle.vin).takeIf { draft.vehicle.vin.isNotBlank() }.orEmpty())
        if (v.currentKm != null && v.currentKmDate == null) v = v.copy(currentKmDate = LocalDate.now())
        val old = vehicle(v.id)
        // A safety check may have finished while the editor was open: keep its result.
        v = v.copy(insights = old?.insights ?: v.insights)
        commit(data.copy(vehicles = data.vehicles.filterNot { it.id == v.id } + v))
        vehicleDraft = null
        val modelChanged = old == null || old.make != v.make || old.model != v.model || old.year != v.year
        if (modelChanged && v.make.isNotBlank() && v.model.isNotBlank() && safetyYear(v) != null) {
            checkSafetyInBackground(v.id)
        }
        if (draft.isNew) {
            history.clear()
            history.addLast(Screen.Vehicles)
            screen = Screen.VehicleDetail(v.id)
        } else {
            back()
        }
        ReminderWorker.runNow(getApplication())
    }

    fun deleteVehicle(id: String) {
        data.records.filter { it.vehicleId == id }.forEach { store.deleteAttachments(it.id) }
        commit(data.copy(vehicles = data.vehicles.filterNot { it.id == id }, records = data.records.filterNot { it.vehicleId == id }))
        history.clear()
        vehicleDraft = null
        screen = Screen.Vehicles
    }

    fun updateKm(vehicleId: String, km: Int) {
        val v = vehicle(vehicleId) ?: return
        commit(data.copy(vehicles = data.vehicles.map { if (it.id == vehicleId) v.copy(currentKm = km, currentKmDate = LocalDate.now()) else it }))
        ReminderWorker.runNow(getApplication())
    }

    /** Reads the VIN plate / registration certificate on the collected pages into the vehicle draft. */
    fun readVehicleFromPages(useAi: Boolean = hasAi) {
        val files = pages
        if (files.isEmpty()) return
        if (!useAi) {
            readVehicleOnPhone(files)
            return
        }
        val vin = vehicleDraft?.vehicle?.vin?.takeIf { it.isNotBlank() }?.let { VinDecoder.decode(it) }
        runAi("$aiName bere dokument …") { ai ->
            val info = ai.readVehicle(files.map(store::toAttachment), vin, LocalDate.now())
            vehicleDraft = vehicleDraft?.let { d ->
                d.copy(
                    vehicle = info.applyTo(d.vehicle, LocalDate.now()),
                    aiNote = info.rawText ?: listOf(info.notes, info.confidence.ifBlank { null }?.let { "Zanesljivost: $it" })
                        .filter { !it.isNullOrBlank() }.joinToString("\n"),
                )
            }
            clearPages()
        }
    }

    /**
     * Free path: text recognition on the phone, rule-based reading of VIN and registration fields,
     * then the free NHTSA database for model and engine when a VIN was found.
     */
    private fun readVehicleOnPhone(files: List<File>) {
        runLocal("Berem besedilo na telefonu …") {
            val text = ocr.read(files)
            val info = OcrParser.parseVehicle(text, LocalDate.now())
            var note = info.notes
            val decoded = info.vin.takeIf { it.isNotBlank() }?.let { VinDecoder.decode(it) }
            if (decoded != null) note += "\nVIN: ${info.vin} (${decoded.summary()})"
            vehicleDraft = vehicleDraft?.let { d ->
                val read = info.applyTo(d.vehicle, LocalDate.now())
                d.copy(
                    vehicle = read.copy(
                        model = read.model.ifBlank { decoded?.model.orEmpty() },
                        variant = read.variant.ifBlank { decoded?.generation.orEmpty() },
                    ),
                    aiNote = note,
                )
            }
            if (info.vin.isNotBlank() && (info.model.isBlank() || info.powerKw == null)) {
                busy = "Iščem VIN v spletni bazi …"
                val online = try {
                    VpicClient.lookup(info.vin)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    VinLookup(null, "Spletna baza ni dosegljiva.")
                }
                note += "\nSpletna baza: ${online.message}"
                // Values read from the document win; the database only fills what is still empty.
                vehicleDraft = vehicleDraft?.let { d ->
                    d.copy(vehicle = online.info?.let { found -> mergeMissing(d.vehicle, found) } ?: d.vehicle, aiNote = note)
                }
            }
            if (text.isBlank()) error = "Na sliki ni bilo prepoznanega besedila. Poskusite z ostrejšo, bolje osvetljeno fotografijo."
            clearPages()
        }
    }

    private fun mergeMissing(v: Vehicle, f: com.muri.carlog.core.VehicleInfo): Vehicle = v.copy(
        make = v.make.ifBlank { f.make },
        model = v.model.ifBlank { f.model },
        variant = v.variant.ifBlank { f.variant },
        year = v.year ?: f.year,
        engine = v.engine.ifBlank { f.engine },
        engineCode = v.engineCode.ifBlank { f.engineCode },
        fuel = v.fuel.ifBlank { f.fuel },
        powerKw = v.powerKw ?: f.powerKw,
        displacementCcm = v.displacementCcm ?: f.displacementCcm,
        transmission = v.transmission.ifBlank { f.transmission },
    )

    // --- Recalls and known faults ------------------------------------------------------

    private fun safetyYear(v: Vehicle): Int? = v.year ?: v.firstRegistration?.year

    /** Free check (NHTSA recalls and owner complaints), with a progress dialog. */
    fun checkSafety(vehicleId: String) {
        val v = vehicle(vehicleId) ?: return
        val year = safetyYear(v)
        if (v.make.isBlank() || v.model.isBlank() || year == null) {
            error = "Za preverjanje vnesite znamko, model in letnik vozila."
            return
        }
        runLocal("Preverjam odpoklice in pritožbe lastnikov …") {
            val report = NhtsaSafety.check(v.make, v.model, year)
            storeSafety(vehicleId, report)
            message = "Najdeno: ${report.recalls.size} odpoklicev, ${report.issues.size} znanih težav."
        }
    }

    private fun checkSafetyInBackground(vehicleId: String) {
        val v = vehicle(vehicleId) ?: return
        val year = safetyYear(v) ?: return
        viewModelScope.launch {
            runCatching { NhtsaSafety.check(v.make, v.model, year) }.getOrNull()?.let { storeSafety(vehicleId, it) }
        }
    }

    /** Replaces what NHTSA returned before; findings of the AI research stay. */
    private fun storeSafety(vehicleId: String, report: SafetyReport) {
        val current = vehicle(vehicleId) ?: return
        val old = current.insights
        val keep = { source: String -> !source.startsWith("NHTSA") }
        val insights = VehicleInsights(
            updated = LocalDate.now(),
            recalls = report.recalls + old?.recalls.orEmpty().filter { keep(it.source) },
            issues = report.issues + old?.issues.orEmpty().filter { keep(it.source) },
            notes = report.notes + old?.notes.orEmpty().filterNot { it.startsWith("NHTSA") },
            summary = old?.summary.orEmpty(),
            dismissed = old?.dismissed.orEmpty(),
        )
        commit(data.copy(vehicles = data.vehicles.map { if (it.id == vehicleId) current.copy(insights = insights) else it }))
        ReminderWorker.runNow(getApplication())
    }

    /** Forums, reliability reports and EU recall databases via the AI's web search (needs a key). */
    fun researchIssues(vehicleId: String) {
        val v = vehicle(vehicleId) ?: return
        val km = ReminderEngine.estimateKm(v, records(vehicleId), LocalDate.now())?.km
        runAi("$aiName išče znane težave in odpoklice za ${v.title} …") { ai ->
            val result = ai.researchIssues(v, km, LocalDate.now())
            val raw = result.rawText
            if (raw != null) {
                error = "$aiName ni vrnil berljivega odgovora.\n\n${raw.take(800)}"
                return@runAi
            }
            val current = vehicle(vehicleId) ?: return@runAi
            val old = current.insights
            val fromNhtsa = { source: String -> source.startsWith("NHTSA") }
            val insights = VehicleInsights(
                updated = LocalDate.now(),
                recalls = old?.recalls.orEmpty().filter { fromNhtsa(it.source) } + result.recalls,
                issues = old?.issues.orEmpty().filter { fromNhtsa(it.source) } + result.issues,
                notes = old?.notes.orEmpty().filter { it.startsWith("NHTSA") } +
                    "$aiName: ${result.issues.size} znanih težav, ${result.recalls.size} odpoklicev (${fmt(LocalDate.now())}).",
                summary = result.summary,
                dismissed = old?.dismissed.orEmpty(),
            )
            commit(data.copy(vehicles = data.vehicles.map { if (it.id == vehicleId) current.copy(insights = insights) else it }))
            message = "Najdeno: ${result.issues.size} znanih težav, ${result.recalls.size} odpoklicev."
            ReminderWorker.runNow(getApplication())
        }
    }

    /** Marks a recall/known-fault reminder as checked, so it stops showing. */
    fun dismissInsight(vehicleId: String, key: String) {
        val v = vehicle(vehicleId) ?: return
        val insights = v.insights ?: return
        commit(data.copy(vehicles = data.vehicles.map { if (it.id == vehicleId) v.copy(insights = insights.copy(dismissed = insights.dismissed + key)) else it }))
    }

    /** Decodes the typed VIN: offline, then the free NHTSA database, then Claude (if a key is set). */
    fun decodeVin() {
        val raw = vehicleDraft?.vehicle?.vin.orEmpty()
        val info = VinDecoder.decode(raw)
        if (!info.valid) {
            error = info.problems.joinToString(" ")
            return
        }
        updateVehicleDraft { v ->
            v.copy(
                vin = info.vin,
                make = v.make.ifBlank { info.manufacturer?.substringBefore(" (").orEmpty() },
                model = v.model.ifBlank { info.model.orEmpty() },
                variant = v.variant.ifBlank { info.generation.orEmpty() },
                year = v.year ?: info.modelYearGuess.takeUnless { info.yearUncertain },
            )
        }
        val offline = buildString {
            append("Brez povezave: ${info.summary()}")
            if (info.yearUncertain) append("\nLetnik iz 10. znaka pri evropskih znamkah ni vedno zanesljiv; preverite ga na prometnem dovoljenju (polje B).")
            if (info.checkDigitOk == false) append("\nKontrolna številka se ne ujema: preverite, ali je VIN pravilno vnesen.")
            if (info.model != null) append("\nModel prepoznan iz kode proizvajalca v VIN.")
            if (info.region == "Evropa") append("\nOznaka motorja pri evropskih vozilih ni zapisana v VIN. Pri VW, Audi, Škoda, Seat je na nalepki s podatki vozila (servisna knjižica ali prostor za rezervno kolo).")
        }
        vehicleDraft = vehicleDraft?.copy(aiNote = offline)
        job?.cancel()
        busy = "Iščem VIN v spletni bazi …"
        job = viewModelScope.launch {
            var note = offline
            try {
                // 1) Free online database, no key needed.
                val online = try {
                    VpicClient.lookup(info.vin)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    VinLookup(null, "Spletna baza ni dosegljiva (${e.message ?: e.javaClass.simpleName}).")
                }
                note += "\n\nSpletna baza: ${online.message}"
                online.info?.let { found ->
                    vehicleDraft = vehicleDraft?.let { d -> d.copy(vehicle = found.applyTo(d.vehicle, LocalDate.now())) }
                }
                vehicleDraft = vehicleDraft?.copy(aiNote = note)

                // 2) Claude with web search, only when a key is set.
                if (hasAi) {
                    busy = "$aiName išče podatke o VIN …"
                    val result = newAi().decodeVin(info, LocalDate.now())
                    note += "\n\n$aiName: " + (result.rawText ?: result.notes)
                    vehicleDraft = vehicleDraft?.let { d -> d.copy(vehicle = result.applyTo(d.vehicle, LocalDate.now()), aiNote = note) }
                } else if (online.info.let { it == null || it.model.isBlank() || it.engine.isBlank() }) {
                    note += "\n\nZa vozila z evropskega trga tapnite \"Preveri v brskalniku\" (VIN se kopira) " +
                        "ali slikajte prometno dovoljenje."
                    vehicleDraft = vehicleDraft?.copy(aiNote = note)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vehicleDraft = vehicleDraft?.copy(aiNote = note)
                error = "Napaka: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    // --- Scanned pages ---------------------------------------------------------------

    fun addPage(uri: Uri) {
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { store.importPage(uri) }
                pages = pages + file
            } catch (e: Exception) {
                error = "Strani ni bilo mogoče dodati: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun removePage(file: File) {
        pages = pages - file
        file.delete()
    }

    fun clearPages() {
        pages = emptyList()
    }

    // --- Service records -------------------------------------------------------------

    fun startScan(vehicleId: String) {
        clearPages()
        open(Screen.Scan(vehicleId))
    }

    fun analyzePages(vehicleId: String, useAi: Boolean = hasAi) {
        val v = vehicle(vehicleId) ?: return
        val files = pages
        if (files.isEmpty()) return
        if (!useAi) {
            runLocal("Berem besedilo na telefonu …") {
                val text = ocr.read(files)
                if (text.isBlank()) {
                    error = "Na dokumentu ni bilo prepoznanega besedila. Poskusite z ostrejšo, bolje osvetljeno fotografijo."
                    return@runLocal
                }
                val scan = OcrParser.parseService(text, v.id, LocalDate.now())
                recordDraft = RecordDraft(scan.record, isNew = true, pages = files, scan = scan)
                pages = emptyList()
                replace(Screen.RecordEdit(vehicleId, null))
            }
            return
        }
        runAi("$aiName bere servisni dokument …") { ai ->
            val scan = ai.readServiceDocument(files.map(store::toAttachment), v, LocalDate.now())
            recordDraft = RecordDraft(scan.record, isNew = true, pages = files, scan = scan)
            pages = emptyList()
            replace(Screen.RecordEdit(vehicleId, null))
        }
    }

    /** Saves the pages without Claude and lets the user type the record. */
    fun manualFromPages(vehicleId: String) {
        recordDraft = RecordDraft(ServiceRecord(vehicleId = vehicleId, date = LocalDate.now()), isNew = true, pages = pages)
        pages = emptyList()
        replace(Screen.RecordEdit(vehicleId, null))
    }

    fun startRecordEdit(vehicleId: String, recordId: String?) {
        val existing = recordId?.let(::record)
        val km = vehicle(vehicleId)?.currentKm
        recordDraft = RecordDraft(existing ?: ServiceRecord(vehicleId = vehicleId, date = LocalDate.now(), km = km), isNew = existing == null)
        open(Screen.RecordEdit(vehicleId, recordId))
    }

    fun updateRecordDraft(change: (ServiceRecord) -> ServiceRecord) {
        recordDraft = recordDraft?.let { it.copy(record = change(it.record)) }
    }

    fun saveRecord() {
        val draft = recordDraft ?: return
        val stored = if (draft.pages.isNotEmpty()) store.keepPages(draft.record.id, draft.pages) else emptyList()
        val record = draft.record.copy(attachments = draft.record.attachments + stored)
        commit(data.copy(records = data.records.filterNot { it.id == record.id } + record))
        recordDraft = null
        message = "Zapis shranjen."
        screen = history.removeLastOrNull() ?: Screen.Vehicles
        if (screen !is Screen.VehicleDetail && screen !is Screen.RecordDetail) {
            screen = Screen.VehicleDetail(record.vehicleId)
        }
        ReminderWorker.runNow(getApplication())
    }

    fun deleteRecord(id: String) {
        val r = record(id) ?: return
        store.deleteAttachments(id)
        commit(data.copy(records = data.records.filterNot { it.id == id }))
        history.clear()
        history.addLast(Screen.Vehicles)
        screen = Screen.VehicleDetail(r.vehicleId)
    }

    fun discardRecordDraft() {
        recordDraft?.pages?.forEach { it.delete() }
        recordDraft = null
        back()
    }

    // --- Intervals -------------------------------------------------------------------

    fun setInterval(vehicleId: String, category: Category, setting: IntervalSetting?) {
        val v = vehicle(vehicleId) ?: return
        val intervals = if (setting == null) v.intervals - category else v.intervals + (category to setting)
        commit(data.copy(vehicles = data.vehicles.map { if (it.id == vehicleId) v.copy(intervals = intervals) else it }))
    }

    fun researchSchedule(vehicleId: String) {
        val v = vehicle(vehicleId) ?: return
        val km = ReminderEngine.estimateKm(v, records(vehicleId), LocalDate.now())
        val perYear = km?.kmPerDay?.let { (it * 365).toInt() }
        runAi("$aiName raziskuje servisne intervale za ${v.title} …") { ai ->
            val result = ai.researchSchedule(v, perYear, LocalDate.now())
            if (result.intervals.isEmpty()) {
                error = "$aiName ni vrnil intervalov." + (result.rawText?.let { "\n\n$it" } ?: "")
                return@runAi
            }
            val current = vehicle(vehicleId) ?: return@runAi
            // Intervals the user set by hand stay; Claude's research fills in the rest.
            val manual = current.intervals.filterValues { it.source == "ročno" }
            val researched = result.intervals.mapValues { it.value.copy(source = aiName) }
            val updated = current.copy(
                intervals = researched + manual,
                scheduleResearch = ScheduleResearch(LocalDate.now(), result.summary, result.sources),
            )
            commit(data.copy(vehicles = data.vehicles.map { if (it.id == vehicleId) updated else it }))
            message = "Intervali posodobljeni za ${v.title}."
            ReminderWorker.runNow(getApplication())
        }
    }

    // --- Settings & backup -----------------------------------------------------------

    fun saveSettings(
        newProvider: String, key: String, newModel: String, newOpenAiKey: String, newOpenAiModel: String,
        soonDays: Int, soonKm: Int,
    ) {
        store.provider = newProvider
        store.apiKey = key
        store.model = newModel
        store.openAiKey = newOpenAiKey
        store.openAiModel = newOpenAiModel
        store.soonDays = soonDays
        store.soonKm = soonKm
        provider = store.provider
        apiKey = store.apiKey
        model = store.model
        openAiKey = store.openAiKey
        openAiModel = store.openAiModel
        back()
    }

    fun exportJson(): String = data.encode()

    fun importJson(text: String) {
        try {
            val imported = AppData.decode(text)
            commit(imported)
            message = "Uvoženo: ${imported.vehicles.size} vozil, ${imported.records.size} zapisov."
            ReminderWorker.runNow(getApplication())
        } catch (e: Exception) {
            error = "Datoteke ni bilo mogoče uvoziti: ${e.message}"
        }
    }

    fun kmPerYear(vehicleId: String): Int? {
        val v = vehicle(vehicleId) ?: return null
        val est = ReminderEngine.estimateKm(v, records(vehicleId), LocalDate.now()) ?: return null
        return est.kmPerDay?.let { (it * 365).toInt() }
    }

    // --- AI plumbing ----------------------------------------------------------------

    private fun runAi(progress: String, block: suspend (CarAi) -> Unit) {
        if (!hasAi) {
            error = "Za branje dokumentov vnesite API ključ za $aiName v Nastavitvah."
            return
        }
        job?.cancel()
        busy = progress
        job = viewModelScope.launch {
            try {
                block(newAi())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Napaka: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    /** Like [runAi], for work that needs no API key (on-device OCR, free databases). */
    private fun runLocal(progress: String, block: suspend () -> Unit) {
        job?.cancel()
        busy = progress
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Napaka: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    fun cancelWork() {
        job?.cancel()
        busy = null
    }
}
