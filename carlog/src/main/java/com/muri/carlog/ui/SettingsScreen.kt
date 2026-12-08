package com.muri.carlog.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.muri.carlog.notify.ReminderWorker
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel) {
    val context = LocalContext.current
    var key by remember { mutableStateOf(vm.apiKey) }
    var model by remember { mutableStateOf(vm.model) }
    var provider by remember { mutableStateOf(vm.provider) }
    var openKey by remember { mutableStateOf(vm.openAiKey) }
    var openModel by remember { mutableStateOf(vm.openAiModel) }
    var soonDays by remember { mutableStateOf<Int?>(vm.store.soonDays) }
    var soonKm by remember { mutableStateOf<Int?>(vm.store.soonKm) }
    var pendingImport by remember { mutableStateOf<String?>(null) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)!!.use { it.write(vm.exportJson().toByteArray()) }
            }.onSuccess { vm.message = "Varnostna kopija shranjena." }
                .onFailure { vm.error = "Izvoz ni uspel: ${it.message}" }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
                .onSuccess { pendingImport = it }
                .onFailure { vm.error = "Datoteke ni mogoče prebrati: ${it.message}" }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Nastavitve") },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Nazaj") } },
            )
        },
    ) { padding ->
        AppDialogs(vm)
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Branje dokumentov z umetno inteligenco", style = MaterialTheme.typography.titleMedium)
            Text(
                "AI prebere prometno dovoljenje, VIN, servisne naloge in račune ter poišče servisne intervale " +
                    "proizvajalca. Izberite ponudnika, za katerega imate API ključ. Brez ključa aplikacija deluje " +
                    "z ročnim vnosom, spletnim preverjanjem VIN in splošnimi intervali.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = provider == "claude", onClick = { provider = "claude" }, label = { Text("Claude (Anthropic)") })
                FilterChip(selected = provider == "openai", onClick = { provider = "openai" }, label = { Text("ChatGPT (OpenAI)") })
            }
            if (provider == "openai") {
                OutlinedTextField(
                    value = openKey, onValueChange = { openKey = it },
                    label = { Text("OpenAI API ključ") },
                    placeholder = { Text("sk-…") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = openModel, onValueChange = { openModel = it },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Ključ ustvarite na platform.openai.com (API keys). API se plača ločeno od naročnine ChatGPT Plus: " +
                        "na računu potrebujete dobroimetje (Billing). Model mora podpirati slike; če OpenAI model umakne, " +
                        "tu vpišite novejšega.",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                OutlinedTextField(
                    value = key, onValueChange = { key = it },
                    label = { Text("Anthropic API ključ") },
                    placeholder = { Text("sk-ant-…") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model, onValueChange = { model = it },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Ključ ustvarite na platform.claude.com (API keys). API se plača ločeno od naročnine Claude.ai: " +
                        "na računu potrebujete dobroimetje (Billing). Za nižje stroške vpišite model claude-haiku-5-5.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "Stroški gredo na vaš račun pri izbranem ponudniku: branje dokumenta stane nekaj centov, raziskava " +
                    "intervalov (s spletnim iskanjem) nekoliko več. Pri ponudniku nastavite mesečno omejitev porabe. " +
                    "Ključ je shranjen samo v zasebnem prostoru te aplikacije na tem telefonu.",
                style = MaterialTheme.typography.bodySmall,
            )

            Text("Opomniki", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Opozori dni prej", soonDays, { soonDays = it }, Modifier.weight(1f), suffix = "dni")
                NumberField("Opozori km prej", soonKm, { soonKm = it }, Modifier.weight(1f), suffix = "km")
            }
            OutlinedButton(onClick = {
                val ok = ReminderWorker.postNotification(context, "test", "Avto Dnevnik", listOf("Preizkus obvestila"))
                if (!ok) vm.error = "Obvestila niso dovoljena. Vklopite jih v nastavitvah telefona za Avto Dnevnik."
            }) { Text("Preizkusi obvestilo") }

            Text("Varnostna kopija", style = MaterialTheme.typography.titleMedium)
            Text(
                "Vsi podatki so samo na tem telefonu. Izvoz shrani vozila in zgodovino v datoteko JSON (brez skeniranih slik). " +
                    "Shranite jo npr. na Google Drive ali OneDrive.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { exporter.launch("avto-dnevnik-${LocalDate.now()}.json") }) { Text("Izvozi") }
                OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("Uvozi") }
            }

            Button(
                onClick = { vm.saveSettings(provider, key, model, openKey, openModel, (soonDays ?: 30).coerceIn(1, 365), (soonKm ?: 1500).coerceIn(100, 50_000)) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp),
            ) { Text("Shrani") }
        }
    }

    pendingImport?.let { text ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Uvozim varnostno kopijo?") },
            text = { Text("Uvoz zamenja VSE trenutne podatke v aplikaciji s podatki iz datoteke. Skenirane slike obstoječih zapisov ostanejo le, če so v kopiji isti zapisi.") },
            confirmButton = { TextButton(onClick = { pendingImport = null; vm.importJson(text) }) { Text("Zamenjaj podatke") } },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Prekliči") } },
        )
    }
}
