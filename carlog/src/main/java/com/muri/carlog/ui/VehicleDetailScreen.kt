package com.muri.carlog.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.muri.carlog.core.Category
import com.muri.carlog.core.Reminder
import com.muri.carlog.core.ReminderEngine
import com.muri.carlog.core.ServiceRecord
import com.muri.carlog.core.Status
import com.muri.carlog.core.Vehicle
import com.muri.carlog.core.fmt
import com.muri.carlog.core.fmtKm
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VehicleDetailScreen(vm: AppViewModel, vehicle: Vehicle) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(vehicle.title) },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Nazaj") } },
                actions = { IconButton(onClick = { vm.startVehicleEdit(vehicle.id) }) { Icon(Icons.Default.Edit, "Uredi vozilo") } },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End) {
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Skeniraj servisni nalog / račun") }, onClick = { menu = false; vm.startScan(vehicle.id) })
                    DropdownMenuItem(text = { Text("Ročni vnos") }, onClick = { menu = false; vm.startRecordEdit(vehicle.id, null) })
                }
                ExtendedFloatingActionButton(
                    onClick = { menu = true },
                    icon = { Icon(Icons.Default.Add, null) },
                    text = { Text("Nov vnos") },
                )
            }
        },
    ) { padding ->
        AppDialogs(vm)
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Opomniki") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Zgodovina") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Težave") })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("Podatki") })
            }
            when (tab) {
                0 -> RemindersTab(vm, vehicle)
                1 -> HistoryTab(vm, vehicle)
                2 -> IssuesTab(vm, vehicle)
                else -> DataTab(vm, vehicle)
            }
        }
    }
}

@Composable
private fun RemindersTab(vm: AppViewModel, vehicle: Vehicle) {
    val reminders = vm.reminders(vehicle)
    val records = vm.records(vehicle.id)
    val km = ReminderEngine.estimateKm(vehicle, records, LocalDate.now())
    var showAll by rememberSaveable { mutableStateOf(false) }
    val shown = if (showAll) reminders else reminders.filter { it.status != Status.OK && it.status != Status.UNKNOWN }
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { KmCard(vm, vehicle, km?.km, km?.kmPerDay) }
        if (records.isEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        "Še ni servisnih zapisov. Tapnite \"Nov vnos\" in skenirajte zadnji servisni nalog ali račun, " +
                            "da se izračunajo naslednji roki.",
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
        if (shown.isEmpty()) {
            item { Text("Ni zapadlih opravil.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp)) }
        }
        items(shown, key = { it.key }) { r ->
            ReminderCard(r, vehicle, onChecked = if (r.key.startsWith("issue-") || r.key.startsWith("recalls-")) {
                { vm.dismissInsight(vehicle.id, r.key) }
            } else null)
        }
        item {
            TextButton(onClick = { showAll = !showAll }) {
                Text(if (showAll) "Prikaži samo opravila, ki zahtevajo pozornost" else "Prikaži vse (tudi v redu in brez podatkov)")
            }
        }
    }
}

@Composable
private fun KmCard(vm: AppViewModel, vehicle: Vehicle, estimate: Int?, perDay: Double?) {
    var input by remember(vehicle.currentKm) { mutableStateOf<Int?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Kilometri", style = MaterialTheme.typography.titleMedium)
            Text(
                buildString {
                    append(estimate?.let { "Ocena danes: ${fmtKm(it)}" } ?: "Ni podatka o kilometrih.")
                    perDay?.let { append(" · približno ${fmtKm((it * 365).toInt())} na leto") }
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            vehicle.currentKmDate?.let { Text("Zadnji ročni vpis: ${fmtKm(vehicle.currentKm)} (${fmt(it)})", style = MaterialTheme.typography.bodySmall) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Novo stanje", input, { input = it }, Modifier.weight(1f), suffix = "km")
                Button(enabled = input != null, onClick = {
                    input?.let { vm.updateKm(vehicle.id, it) }
                    input = null
                }) { Text("Shrani") }
            }
        }
    }
}

@Composable
private fun ReminderCard(r: Reminder, vehicle: Vehicle, onChecked: (() -> Unit)? = null) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusBadge(r.status)
                Spacer(Modifier.width(8.dp))
                Text(r.title, style = MaterialTheme.typography.titleSmall)
            }
            Text(r.detail, style = MaterialTheme.typography.bodyMedium)
            val due = r.dueDate
            if (due != null && r.status != Status.UNKNOWN) {
                TextButton(onClick = { addToCalendar(context, "${vehicle.title}: ${r.title}", r.detail, due) }, contentPadding = PaddingValues(0.dp)) {
                    Text("Dodaj v koledar")
                }
            }
            if (onChecked != null) {
                TextButton(onClick = onChecked, contentPadding = PaddingValues(0.dp)) { Text("Preverjeno, skrij") }
            }
        }
    }
}

private fun addToCalendar(context: Context, title: String, description: String, date: LocalDate) {
    val start = date.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val intent = Intent(Intent.ACTION_INSERT)
        .setData(CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, title)
        .putExtra(CalendarContract.Events.DESCRIPTION, description)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 60 * 60 * 1000)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "Ni aplikacije za koledar.", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun HistoryTab(vm: AppViewModel, vehicle: Vehicle) {
    val records = vm.records(vehicle.id)
    var filter by rememberSaveable { mutableStateOf<Category?>(null) }
    val present = records.flatMap { it.categories }.toSet().sortedBy { it.ordinal }
    val shown = filter?.let { f -> records.filter { f in it.categories } } ?: records
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (present.isNotEmpty()) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("Vse") })
                    present.forEach { c ->
                        FilterChip(selected = filter == c, onClick = { filter = if (filter == c) null else c }, label = { Text(c.label) })
                    }
                }
            }
        }
        val total = shown.mapNotNull { it.totalCost }.sum()
        if (shown.isNotEmpty()) {
            item {
                Text(
                    "${shown.size} zapisov" + (if (total > 0) " · skupaj ${formatMoney(total)}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            item { Text("Ni zapisov.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(shown, key = { it.id }) { RecordCard(it, filter) { vm.open(Screen.RecordDetail(it.id)) } }
    }
}

@Composable
private fun RecordCard(r: ServiceRecord, highlight: Category?, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row {
                Text(fmt(r.date), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                r.km?.let { Text(fmtKm(it), style = MaterialTheme.typography.titleSmall) }
            }
            if (r.workshop.isNotBlank()) Text(r.workshop, style = MaterialTheme.typography.bodySmall)
            val items = if (highlight != null) r.items.filter { it.category == highlight } else r.items
            items.take(6).forEach { item ->
                Text("• ${item.category.label}" + item.description.takeIf { it.isNotBlank() && it != item.category.label }?.let { ": $it" }.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            }
            if (items.size > 6) Text("… in še ${items.size - 6}", style = MaterialTheme.typography.bodySmall)
            Row {
                formatMoney(r.totalCost, r.currency)?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)) }
                    ?: Spacer(Modifier.weight(1f))
                if (r.attachments.isNotEmpty()) Text("📄 ${r.attachments.size}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun DataTab(vm: AppViewModel, vehicle: Vehicle) {
    val uriHandler = LocalUriHandler.current
    val records = vm.records(vehicle.id)
    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SectionTitle("Vozilo")
        InfoRow("Znamka in model", vehicle.title)
        InfoRow("Različica", vehicle.variant)
        InfoRow("Letnik", vehicle.year?.toString())
        InfoRow("VIN", vehicle.vin)
        InfoRow("Registrska oznaka", vehicle.plate)
        InfoRow("Motor", listOf(vehicle.engine, vehicle.engineCode).filter { it.isNotBlank() }.joinToString(" · "))
        InfoRow("Gorivo", vehicle.fuel)
        InfoRow("Moč", vehicle.powerKw?.let { "$it kW (${(it * 1.36).toInt()} KM)" })
        InfoRow("Prostornina", vehicle.displacementCcm?.let { "$it ccm" })
        InfoRow("Menjalnik", vehicle.transmission)
        InfoRow("Prva registracija", vehicle.firstRegistration?.let(::fmt))
        InfoRow("Registracija do", vehicle.registrationExpiry?.let(::fmt))
        InfoRow("Zavarovanje do", vehicle.insuranceExpiry?.let(::fmt))
        InfoRow("Pnevmatike", if (vehicle.seasonalTyres) "letne in zimske" else "celoletne")
        InfoRow("Opombe", vehicle.notes)

        SectionTitle("Zadnje menjave")
        val last = Category.entries.mapNotNull { c -> records.firstOrNull { c in it.categories }?.let { c to it } }
        if (last.isEmpty()) Text("Ni zapisov.", style = MaterialTheme.typography.bodyMedium)
        last.forEach { (c, r) -> InfoRow(c.label, fmt(r.date) + (r.km?.let { ", ${fmtKm(it)}" } ?: "")) }
        val total = records.mapNotNull { it.totalCost }.sum()
        if (total > 0) InfoRow("Stroški skupaj", formatMoney(total))

        SectionTitle("Servisni intervali")
        val research = vehicle.scheduleResearch
        if (research != null) {
            Text("Raziskano ${fmt(research.researchedOn)}", style = MaterialTheme.typography.labelSmall)
            Text(research.summary, style = MaterialTheme.typography.bodyMedium)
            research.sources.take(6).forEach { s ->
                Text(
                    s.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { runCatching { uriHandler.openUri(s.url) } }.padding(vertical = 3.dp),
                )
            }
        } else {
            Text(
                "Uporabljajo se splošni intervali. ${vm.aiName} lahko poišče intervale proizvajalca za točno ta model in motor.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp, bottom = 96.dp)) {
            OutlinedButton(onClick = { vm.open(Screen.Intervals(vehicle.id)) }) { Text("Uredi intervale") }
            Button(onClick = { vm.researchSchedule(vehicle.id) }) { Text(if (research == null) "Raziskaj s ${vm.aiName}" else "Raziskaj znova") }
        }
    }
}
