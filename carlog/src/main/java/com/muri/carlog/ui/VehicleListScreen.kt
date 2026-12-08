package com.muri.carlog.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.muri.carlog.core.Status
import com.muri.carlog.core.fmtKm

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VehicleListScreen(vm: AppViewModel) {
    // Reminders arrive as notifications, which need permission on Android 13+.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Avto Dnevnik") },
                actions = { IconButton(onClick = { vm.open(Screen.Settings) }) { Icon(Icons.Default.Settings, "Nastavitve") } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { vm.startVehicleEdit(null) },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Dodaj vozilo") },
            )
        },
    ) { padding ->
        AppDialogs(vm)
        if (vm.data.vehicles.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Še ni vozil", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Dodajte vozilo: vpišite podatke, VIN ali slikajte prometno dovoljenje. Nato skenirajte " +
                        "servisne naloge in račune, aplikacija pa sestavi zgodovino vzdrževanja in vas opomni na servis.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (!vm.hasAi) {
                    Text(
                        "Za skeniranje dokumentov vnesite Anthropic API ključ v Nastavitvah.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(vm.data.vehicles.sortedBy { it.title }, key = { it.id }) { vehicle ->
                    val reminders = vm.reminders(vehicle)
                    val urgent = reminders.filter { it.status == Status.OVERDUE || it.status == Status.DUE_SOON }
                    Card(Modifier.fillMaxWidth().clickable { vm.open(Screen.VehicleDetail(vehicle.id)) }) {
                        Column(Modifier.padding(16.dp)) {
                            Text(vehicle.title, style = MaterialTheme.typography.titleLarge)
                            if (vehicle.subtitle.isNotBlank()) Text(vehicle.subtitle, style = MaterialTheme.typography.bodyMedium)
                            val km = com.muri.carlog.core.ReminderEngine.estimateKm(vehicle, vm.records(vehicle.id), java.time.LocalDate.now())
                            km?.let { Text("Ocena stanja: ${fmtKm(it.km)}", style = MaterialTheme.typography.bodySmall) }
                            Spacer(Modifier.padding(top = 8.dp))
                            if (urgent.isEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusBadge(Status.OK)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Ni zapadlih opravil", style = MaterialTheme.typography.bodyMedium)
                                }
                            } else {
                                urgent.take(3).forEach { r ->
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                                        StatusBadge(r.status)
                                        Spacer(Modifier.width(8.dp))
                                        Text(r.title, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                if (urgent.size > 3) Text("… in še ${urgent.size - 3}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
