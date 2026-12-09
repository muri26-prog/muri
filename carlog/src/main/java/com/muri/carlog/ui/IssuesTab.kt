package com.muri.carlog.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.muri.carlog.core.KnownIssue
import com.muri.carlog.core.Recall
import com.muri.carlog.core.ReminderEngine
import com.muri.carlog.core.SafetyLinks
import com.muri.carlog.core.Vehicle
import com.muri.carlog.core.fmt
import com.muri.carlog.core.fmtKm
import java.time.LocalDate

/** Recalls, known faults by mileage and links to forums for the vehicle. */
@Composable
fun IssuesTab(vm: AppViewModel, vehicle: Vehicle) {
    val insights = vehicle.insights
    val km = ReminderEngine.estimateKm(vehicle, vm.records(vehicle.id), LocalDate.now())?.km
    val uri = LocalUriHandler.current
    val open = { url: String -> runCatching { uri.openUri(url) }; Unit }
    // Faults the car is reaching now come first.
    val issues = insights?.issues.orEmpty().sortedWith(
        compareBy<KnownIssue> { if (km != null && isNear(it, km)) 0 else 1 }.thenByDescending { it.reports ?: 0 },
    )
    var showAllIssues by rememberSaveable { mutableStateOf(false) }

    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Odpoklici in znane težave", style = MaterialTheme.typography.titleMedium)
                    Text(
                        insights?.let { "Zadnje preverjanje: ${fmt(it.updated)}" }
                            ?: "Še ni preverjeno. Brezplačno preverjanje uporablja javno bazo NHTSA (odpoklici in pritožbe lastnikov).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    insights?.notes?.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.checkSafety(vehicle.id) }) { Text("Preveri brezplačno") }
                        if (vm.hasAi) {
                            OutlinedButton(onClick = { vm.researchIssues(vehicle.id) }) { Text("Forumi (${vm.aiName})") }
                        }
                    }
                    if (!vm.hasAi) {
                        Text(
                            "Evropske forume, TÜV, ADAC in KBA odprete s povezavami spodaj. Samodejni povzetek forumov " +
                                "zahteva API ključ (Nastavitve).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        insights?.summary?.takeIf { it.isNotBlank() }?.let { summary ->
            item { Text(summary, style = MaterialTheme.typography.bodyMedium) }
        }

        if (insights != null) {
            item { SectionTitle("Odpoklici in tovarniške akcije (${insights.recalls.size})") }
            if (insights.recalls.isEmpty()) {
                item { Text("Ni najdenih odpoklicev v preverjenih virih.", style = MaterialTheme.typography.bodyMedium) }
            }
            items(insights.recalls) { RecallCard(it, open) }

            item {
                SectionTitle("Znane težave po kilometrih (${issues.size})")
                km?.let { Text("Vaše vozilo: približno ${fmtKm(it)}. Težave pri tem km so označene.", style = MaterialTheme.typography.bodySmall) }
            }
            if (issues.isEmpty()) {
                item { Text("Ni dovolj prijav za ta model.", style = MaterialTheme.typography.bodyMedium) }
            }
            val shown = if (showAllIssues) issues else issues.take(12)
            items(shown) { IssueCard(it, km != null && isNear(it, km), open) }
            if (issues.size > shown.size || showAllIssues) {
                item {
                    TextButton(onClick = { showAllIssues = !showAllIssues }) {
                        Text(if (showAllIssues) "Prikaži manj" else "Prikaži vse (${issues.size})")
                    }
                }
            }
        }

        val links = SafetyLinks.forVehicle(vehicle)
        if (links.isNotEmpty()) {
            links.groupBy { it.group }.forEach { (group, list) ->
                item { SectionTitle(group) }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        list.forEach { link ->
                            Text(
                                link.title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth().clickable { open(link.url) }.padding(vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        } else {
            item { Text("Vnesite znamko in model vozila.", style = MaterialTheme.typography.bodyMedium) }
        }
        item {
            Text(
                "Podatki NHTSA veljajo za ameriški trg. Odpoklic za vaše vozilo vedno potrdi pooblaščeni servis po VIN.",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

private fun isNear(issue: KnownIssue, km: Int): Boolean {
    val from = issue.kmFrom ?: return false
    return km in (from - 10_000)..(issue.kmTo ?: (from + 40_000))
}

@Composable
private fun RecallCard(r: Recall, open: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.component.ifBlank { r.id }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                r.date?.let { Text(fmt(it), style = MaterialTheme.typography.labelSmall) }
            }
            if (r.summary.isNotBlank()) Text(r.summary, style = MaterialTheme.typography.bodyMedium, maxLines = 6)
            if (r.consequence.isNotBlank()) Text("Posledica: ${r.consequence}", style = MaterialTheme.typography.bodySmall, maxLines = 3)
            if (r.remedy.isNotBlank()) Text("Popravilo: ${r.remedy}", style = MaterialTheme.typography.bodySmall, maxLines = 3)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.id} · ${r.source}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                if (r.url.isNotBlank()) TextButton(onClick = { open(r.url) }) { Text("Vir") }
            }
        }
    }
}

@Composable
private fun IssueCard(i: KnownIssue, near: Boolean, open: (String) -> Unit) {
    val colors = if (near) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer) else CardDefaults.cardColors()
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(i.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (i.severity.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    AssistChip(onClick = {}, label = { Text(i.severity) })
                }
            }
            val range = when {
                i.kmFrom != null && i.kmTo != null && i.kmTo != i.kmFrom -> "Običajno pri ${fmtKm(i.kmFrom)} do ${fmtKm(i.kmTo)}"
                i.kmFrom != null -> "Običajno okoli ${fmtKm(i.kmFrom)}"
                else -> "Kilometri niso navedeni"
            }
            Text(range + if (near) " · vaše vozilo je v tem območju" else "", style = MaterialTheme.typography.labelMedium)
            if (i.description.isNotBlank()) Text(i.description, style = MaterialTheme.typography.bodyMedium, maxLines = 6)
            if (i.fix.isNotBlank()) Text("Popravilo: ${i.fix}", style = MaterialTheme.typography.bodySmall)
            Text(listOfNotNull(i.component.ifBlank { null }, i.source).joinToString(" · "), style = MaterialTheme.typography.labelSmall)
            i.links.take(3).forEach { s ->
                Text(
                    s.title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.clickable { open(s.url) }.padding(vertical = 3.dp),
                )
            }
        }
    }
}
