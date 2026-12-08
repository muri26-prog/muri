package com.muri.carlog.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.muri.carlog.core.ServiceRecord
import com.muri.carlog.core.fmt
import com.muri.carlog.core.fmtKm

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordDetailScreen(vm: AppViewModel, record: ServiceRecord) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(fmt(record.date)) },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Nazaj") } },
                actions = {
                    IconButton(onClick = { vm.startRecordEdit(record.vehicleId, record.id) }) { Icon(Icons.Default.Edit, "Uredi") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Izbriši") }
                },
            )
        },
    ) { padding ->
        AppDialogs(vm)
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            InfoRow("Vozilo", vm.vehicle(record.vehicleId)?.title)
            InfoRow("Datum", fmt(record.date))
            InfoRow("Kilometri", record.km?.let(::fmtKm))
            InfoRow("Servis", record.workshop)
            InfoRow("Dokument", record.documentNumber)
            InfoRow("Skupaj", formatMoney(record.totalCost, record.currency))
            InfoRow("Vir", if (record.scanned) "skenirano, prebral Claude" else "ročni vnos")

            if (record.attachments.isNotEmpty()) {
                SectionTitle("Skenirane strani")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(record.attachments) { name ->
                        val file = vm.store.attachmentFile(name)
                        PageThumb(file, Modifier.size(96.dp, 128.dp)) { openFile(context, file) }
                    }
                }
            }

            SectionTitle("Opravljena dela")
            if (record.items.isEmpty()) Text("Ni vpisanih del.", style = MaterialTheme.typography.bodyMedium)
            record.items.forEach { item ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(item.category.label, style = MaterialTheme.typography.titleSmall)
                        if (item.description.isNotBlank()) Text(item.description, style = MaterialTheme.typography.bodyMedium)
                        val meta = listOfNotNull(
                            item.position.ifBlank { null },
                            item.quantity.ifBlank { null },
                            item.partNumber.ifBlank { null }?.let { "št. dela $it" },
                            formatMoney(item.cost, record.currency),
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (record.recommendations.isNotEmpty()) {
                SectionTitle("Priporočila servisa")
                record.recommendations.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
            }
            if (record.nextServiceDate != null || record.nextServiceKm != null) {
                SectionTitle("Naslednji servis")
                Text(
                    listOfNotNull(record.nextServiceDate?.let(::fmt), record.nextServiceKm?.let(::fmtKm)).joinToString(" ali "),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (record.notes.isNotBlank()) {
                SectionTitle("Opombe")
                Text(record.notes, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Izbrišem zapis?") },
            text = { Text("Zapis z dne ${fmt(record.date)} in njegove skenirane strani bodo izbrisani. Tega ni mogoče razveljaviti.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteRecord(record.id) }) { Text("Izbriši") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Prekliči") } },
        )
    }
}
