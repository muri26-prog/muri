package com.muri.carlog.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.muri.carlog.core.Vehicle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(vm: AppViewModel, vehicle: Vehicle) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Skeniraj dokument") },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Nazaj") } },
            )
        },
    ) { padding ->
        AppDialogs(vm)
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(vehicle.title + vehicle.subtitle.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), style = MaterialTheme.typography.titleMedium)
            Text(
                "Slikajte servisni nalog, račun, potrdilo vulkanizerja, zapisnik tehničnega pregleda ali žig v " +
                    "servisni knjižici. Večstranski dokument slikajte stran za stranjo. Lahko izberete tudi slike ali PDF iz telefona.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Nasvet: dokument naj bo raven, dobro osvetljen in naj zapolni sliko.",
                style = MaterialTheme.typography.bodySmall,
            )
            PageCollector(vm, cameraLabel = if (vm.pages.isEmpty()) "Slikaj" else "Slikaj naslednjo stran")
            Button(
                onClick = { vm.analyzePages(vehicle.id) },
                enabled = vm.pages.isNotEmpty() && vm.hasAi,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Preberi s ${vm.aiName}") }
            if (!vm.hasAi) {
                Text(
                    "Za samodejno branje vnesite Anthropic API ključ v Nastavitvah. Dokument lahko shranite tudi brez branja in podatke vpišete ročno.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(
                onClick = { vm.manualFromPages(vehicle.id) },
                enabled = vm.pages.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Shrani slike in vpiši ročno") }
            Text(
                "Slike se pošljejo ponudniku ${if (vm.usesOpenAi) "OpenAI (ChatGPT)" else "Anthropic (Claude)"} samo za branje tega dokumenta. Shranjene ostanejo le na tem telefonu.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
