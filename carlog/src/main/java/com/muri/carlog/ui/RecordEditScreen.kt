package com.muri.carlog.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.muri.carlog.core.Category
import com.muri.carlog.core.ServiceItem
import com.muri.carlog.core.VinDecoder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordEditScreen(vm: AppViewModel, draft: RecordDraft) {
    val r = draft.record
    val vehicle = vm.vehicle(r.vehicleId)
    val context = LocalContext.current
    var confirmDiscard by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (draft.scan != null) "Preveri prebrano" else if (draft.isNew) "Nov zapis" else "Uredi zapis") },
                navigationIcon = {
                    IconButton(onClick = { if (draft.isNew) confirmDiscard = true else vm.discardRecordDraft() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Nazaj")
                    }
                },
            )
        },
    ) { padding ->
        AppDialogs(vm)
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            draft.scan?.let { scan ->
                val warnings = buildList {
                    if (scan.documentType == "not_service") add("${vm.aiName} meni, da to ni servisni dokument.")
                    if (scan.vin.isNotBlank() && vehicle != null && vehicle.vin.isNotBlank() &&
                        VinDecoder.normalize(vehicle.vin) != scan.vin
                    ) add("VIN na dokumentu (${scan.vin}) se ne ujema z VIN vozila (${vehicle.vin}).")
                    if (scan.confidence == "low") add("Branje je negotovo: preverite vse podatke.")
                    addAll(scan.warnings)
                    scan.rawText?.let { add("${vm.aiName} ni vrnil strukturiranih podatkov:\n$it") }
                }
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (warnings.isEmpty()) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${vm.aiName} je prebral dokument. Preverite in popravite podatke, nato shranite.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        warnings.forEach { w ->
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(Icons.Default.Warning, null, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                                Text(" $w", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            if (draft.pages.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(draft.pages, key = { it.absolutePath }) { page ->
                        PageThumb(page, Modifier.size(72.dp, 96.dp)) { openFile(context, page) }
                    }
                }
            }

            SectionTitle("Dokument")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateField("Datum", r.date, { d -> if (d != null) vm.updateRecordDraft { it.copy(date = d) } }, Modifier.weight(1f), clearable = false)
                NumberField("Kilometri", r.km, { km -> vm.updateRecordDraft { it.copy(km = km) } }, Modifier.weight(1f), suffix = "km")
            }
            TextInput("Servis / delavnica", r.workshop, { s -> vm.updateRecordDraft { it.copy(workshop = s) } })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput("Št. dokumenta", r.documentNumber, { s -> vm.updateRecordDraft { it.copy(documentNumber = s) } }, Modifier.weight(1f))
                AmountField("Skupaj", r.totalCost, { c -> vm.updateRecordDraft { it.copy(totalCost = c) } }, Modifier.weight(1f))
            }

            SectionTitle("Opravljena dela")
            r.items.forEachIndexed { index, item ->
                ItemEditor(
                    item = item,
                    onChange = { changed -> vm.updateRecordDraft { rec -> rec.copy(items = rec.items.toMutableList().also { it[index] = changed }) } },
                    onDelete = { vm.updateRecordDraft { rec -> rec.copy(items = rec.items.filterIndexed { i, _ -> i != index }) } },
                )
            }
            OutlinedButton(onClick = { vm.updateRecordDraft { it.copy(items = it.items + ServiceItem()) } }) {
                Icon(Icons.Default.Add, null)
                Text(" Dodaj delo")
            }

            SectionTitle("Priporočila servisa (ni opravljeno)")
            Text("Ena vrstica = eno priporočilo. Prikažejo se kot opomniki \"Preveri\".", style = MaterialTheme.typography.bodySmall)
            TextInput(
                "Priporočila", r.recommendations.joinToString("\n"),
                { s -> vm.updateRecordDraft { it.copy(recommendations = s.lines().map(String::trim).filter(String::isNotBlank)) } },
                singleLine = false,
            )

            SectionTitle("Naslednji servis (če je naveden)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateField("Datum", r.nextServiceDate, { d -> vm.updateRecordDraft { it.copy(nextServiceDate = d) } }, Modifier.weight(1f))
                NumberField("Pri km", r.nextServiceKm, { km -> vm.updateRecordDraft { it.copy(nextServiceKm = km) } }, Modifier.weight(1f), suffix = "km")
            }
            TextInput("Opombe", r.notes, { s -> vm.updateRecordDraft { it.copy(notes = s) } }, singleLine = false)

            Button(onClick = { vm.saveRecord() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp)) {
                Text("Shrani v zgodovino")
            }
        }
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Zavržem vnos?") },
            text = { Text("Podatki in skenirane strani tega vnosa ne bodo shranjeni.") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; vm.discardRecordDraft() }) { Text("Zavrzi") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Nadaljuj urejanje") } },
        )
    }
}

@Composable
private fun ItemEditor(item: ServiceItem, onChange: (ServiceItem) -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryPicker(item.category, { onChange(item.copy(category = it)) }, Modifier.weight(1f))
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Odstrani delo") }
            }
            TextInput("Opis", item.description, { onChange(item.copy(description = it)) }, singleLine = false)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput("Št. dela", item.partNumber, { onChange(item.copy(partNumber = it)) }, Modifier.weight(1f))
                AmountField("Cena", item.cost, { onChange(item.copy(cost = it)) }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun CategoryPicker(value: Category, onChange: (Category) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(value.label, modifier = Modifier.weight(1f))
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Category.entries.forEach { c ->
                DropdownMenuItem(text = { Text(c.label) }, onClick = { onChange(c); open = false })
            }
        }
    }
}
