package com.muri.carlog.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.muri.carlog.core.Category
import com.muri.carlog.core.IntervalSetting
import com.muri.carlog.core.Vehicle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IntervalsScreen(vm: AppViewModel, vehicle: Vehicle) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Servisni intervali") },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Nazaj") } },
            )
        },
    ) { padding ->
        AppDialogs(vm)
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "Vpišite kilometre in/ali mesece. Opomnik se sproži, kar nastopi prej. Prazno pomeni brez intervala " +
                        "(samo beleženje). Privzete vrednosti so splošne; podatki proizvajalca imajo prednost.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = { vm.researchSchedule(vehicle.id) }, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Poišči intervale proizvajalca (${vm.aiName})")
                }
            }
            items(Category.entries.filter { it != Category.REPAIR && it != Category.OTHER }, key = { it.name }) { c ->
                IntervalRow(vm, vehicle, c)
            }
        }
    }
}

@Composable
private fun IntervalRow(vm: AppViewModel, vehicle: Vehicle, category: Category) {
    val own = vehicle.intervals[category]
    val effective = own ?: IntervalSetting(category.km, category.months, source = "privzeto")
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(category.label, style = MaterialTheme.typography.titleSmall)
                    Text(
                        when (effective.source) {
                            "Claude", "ChatGPT" -> "Vir: ${effective.source} (podatki za ta model)"
                            "ročno" -> "Vir: ročno nastavljeno"
                            else -> "Vir: splošna privzeta vrednost"
                        },
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Switch(
                    checked = effective.enabled,
                    onCheckedChange = { on -> vm.setInterval(vehicle.id, category, effective.copy(enabled = on, source = "ročno")) },
                )
            }
            if (effective.enabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Kilometri", effective.km, { km ->
                        vm.setInterval(vehicle.id, category, effective.copy(km = km, source = "ročno"))
                    }, Modifier.weight(1f), suffix = "km")
                    NumberField("Meseci", effective.months, { m ->
                        vm.setInterval(vehicle.id, category, effective.copy(months = m, source = "ročno"))
                    }, Modifier.weight(1f), suffix = "mes.")
                }
            }
            if (effective.note.isNotBlank()) Text(effective.note, style = MaterialTheme.typography.bodySmall)
            if (own != null) {
                TextButton(onClick = { vm.setInterval(vehicle.id, category, null) }, contentPadding = PaddingValues(0.dp)) {
                    Text("Ponastavi na privzeto")
                }
            }
        }
    }
}
