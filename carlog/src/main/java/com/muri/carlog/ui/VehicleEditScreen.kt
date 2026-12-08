package com.muri.carlog.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.muri.carlog.core.VinDecoder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VehicleEditScreen(vm: AppViewModel, draft: VehicleDraft) {
    val v = draft.vehicle
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    // Pages collected here are only for reading vehicle data; drop leftovers when leaving.
    DisposableEffect(Unit) { onDispose { vm.clearPages() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (draft.isNew) "Novo vozilo" else "Uredi vozilo") },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Nazaj") } },
                actions = {
                    if (!draft.isNew) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Izbriši") }
                },
            )
        },
    ) { padding ->
        AppDialogs(vm)
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionTitle("Hitri vnos")
            Text(
                "Slikajte prometno dovoljenje, tablico z VIN (pod vetrobranskim steklom, na stebričku vrat) " +
                    "ali števec kilometrov. Aplikacija prebere podatke in izpolni polja spodaj, ki jih nato preverite.",
                style = MaterialTheme.typography.bodySmall,
            )
            PageCollector(vm, cameraLabel = "Slikaj dokument")
            if (vm.pages.isNotEmpty()) {
                Button(onClick = { vm.readVehicleFromPages() }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (vm.hasAi) "Preberi podatke s ${vm.aiName}" else "Preberi podatke na telefonu (brezplačno)")
                }
                if (vm.hasAi) {
                    OutlinedButton(onClick = { vm.readVehicleFromPages(useAi = false) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Preberi na telefonu (brezplačno, brez AI)")
                    }
                }
            }

            SectionTitle("VIN (številka šasije)")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput("VIN (17 znakov)", v.vin, { value -> vm.updateVehicleDraft { it.copy(vin = value.uppercase()) } }, Modifier.weight(1f))
                OutlinedButton(onClick = { vm.decodeVin() }) { Text("Dekodiraj") }
            }
            draft.aiNote?.takeIf { it.isNotBlank() }?.let { note ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }
            if (v.vin.length >= 11) {
                TextButton(onClick = { openVinInBrowser(context, v.vin) }) { Text("Preveri v brskalniku") }
            }

            SectionTitle("Vozilo")
            TextInput("Znamka", v.make, { value -> vm.updateVehicleDraft { it.copy(make = value) } })
            TextInput("Model", v.model, { value -> vm.updateVehicleDraft { it.copy(model = value) } })
            TextInput("Različica / generacija", v.variant, { value -> vm.updateVehicleDraft { it.copy(variant = value) } })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Letnik", v.year, { value -> vm.updateVehicleDraft { it.copy(year = value) } }, Modifier.weight(1f))
                TextInput("Registrska oznaka", v.plate, { value -> vm.updateVehicleDraft { it.copy(plate = value.uppercase()) } }, Modifier.weight(1f))
            }
            TextInput("Motor (npr. 2.0 TDI)", v.engine, { value -> vm.updateVehicleDraft { it.copy(engine = value) } })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput("Oznaka motorja", v.engineCode, { value -> vm.updateVehicleDraft { it.copy(engineCode = value.uppercase()) } }, Modifier.weight(1f))
                TextInput("Gorivo", v.fuel, { value -> vm.updateVehicleDraft { it.copy(fuel = value) } }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Moč", v.powerKw, { value -> vm.updateVehicleDraft { it.copy(powerKw = value) } }, Modifier.weight(1f), suffix = "kW")
                NumberField("Prostornina", v.displacementCcm, { value -> vm.updateVehicleDraft { it.copy(displacementCcm = value) } }, Modifier.weight(1f), suffix = "ccm")
            }
            TextInput("Menjalnik", v.transmission, { value -> vm.updateVehicleDraft { it.copy(transmission = value) } })
            DateField("Prva registracija", v.firstRegistration, { value -> vm.updateVehicleDraft { it.copy(firstRegistration = value) } })

            SectionTitle("Stanje in roki")
            NumberField("Trenutni kilometri", v.currentKm, { value ->
                vm.updateVehicleDraft { it.copy(currentKm = value, currentKmDate = java.time.LocalDate.now()) }
            }, suffix = "km")
            DateField("Registracija / tehnični pregled velja do", v.registrationExpiry, { value -> vm.updateVehicleDraft { it.copy(registrationExpiry = value) } })
            DateField("Zavarovanje velja do", v.insuranceExpiry, { value -> vm.updateVehicleDraft { it.copy(insuranceExpiry = value) } })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sezonska menjava pnevmatik", style = MaterialTheme.typography.bodyLarge)
                    Text("Izklopite za celoletne pnevmatike.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = v.seasonalTyres, onCheckedChange = { value -> vm.updateVehicleDraft { it.copy(seasonalTyres = value) } })
            }
            TextInput("Opombe", v.notes, { value -> vm.updateVehicleDraft { it.copy(notes = value) } }, singleLine = false)

            Button(
                onClick = { vm.saveVehicle() },
                enabled = v.make.isNotBlank() || v.model.isNotBlank() || v.vin.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp),
            ) { Text("Shrani vozilo") }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Izbrišem vozilo?") },
            text = { Text("Vozilo ${v.title} in vsa njegova zgodovina (tudi skenirani dokumenti) bodo izbrisani s telefona. Tega ni mogoče razveljaviti.") },
            confirmButton = { TextButton(onClick = { vm.deleteVehicle(v.id) }) { Text("Izbriši") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Prekliči") } },
        )
    }
}

/** Copies the VIN and opens a web search for it, where free VIN decoder sites show up. */
private fun openVinInBrowser(context: Context, vin: String) {
    val clean = VinDecoder.normalize(vin)
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("VIN", clean))
    Toast.makeText(context, "VIN kopiran", Toast.LENGTH_SHORT).show()
    val uri = Uri.parse("https://www.google.com/search?q=" + Uri.encode("VIN decoder $clean"))
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "Ni brskalnika.", Toast.LENGTH_SHORT).show()
    }
}
