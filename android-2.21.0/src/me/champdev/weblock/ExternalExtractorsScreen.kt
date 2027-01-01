package me.champdev.weblock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun ExternalExtractorsScreen(
    state: NexusControlUiState,
    onSelectCategory: (String) -> Unit,
    onToggleExtractor: (String, Boolean) -> Unit,
    onSyncRepo: (String) -> Unit,
    onTestUrl: (String) -> Unit,
    onResetDefaults: () -> Unit
) {
    var showAddRepo by remember { mutableStateOf(false) }
    var repoInput by remember { mutableStateOf("") }
    var testUrlInput by remember { mutableStateOf("") }

    val categories = remember(state.isKidProfile) {
        buildList {
            add(ExternalExtractors.CAT_ALL to "Todos")
            add(ExternalExtractors.CAT_DORAMA to "Doramas")
            add(ExternalExtractors.CAT_ANIME to "Anime")
            add(ExternalExtractors.CAT_MANGA to "Manga")
            add(ExternalExtractors.CAT_VIDEO to "Video")
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .nexusHoverFocusCard(shape = CardDefaults.elevatedShape, focusColor = NexusPalette.RoseDorama),
                    colors = CardDefaults.elevatedCardColors(containerColor = NexusPalette.CardElevated)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Extension,
                                contentDescription = "Páginas y fuentes",
                                tint = NexusPalette.RoseDorama
                            )
                            Column {
                                Text(
                                    text = "Páginas y Fuentes",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Todas las fuentes se agregan y se mantienen activas automáticamente (${state.extractors.size} listas).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusPalette.TextMuted
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = state.isSyncingRepo,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                InoelMascotBanner(
                                    drawableRes = R.drawable.mascot_inoel_loading,
                                    message = "Actualizando páginas y fuentes…",
                                    accent = NexusPalette.CyberCyan
                                )
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { showAddRepo = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("add_extractor_repo_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = NexusPalette.CyberCyan)
                            ) {
                                Icon(Icons.Filled.AddLink, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Añadir Lista", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onResetDefaults,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("reset_extractors_btn")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Volver a las originales")
                                Spacer(Modifier.width(4.dp))
                                Text("Originales")
                            }
                        }
                    }
                }
            }

            // Herramienta avanzada colapsada por defecto con ">"
            item {
                NexusCollapsibleCard(
                    title = "Probar un enlace web",
                    subtitle = "Comprueba si un link abre en el reproductor",
                    icon = Icons.Filled.BugReport,
                    accent = NexusPalette.CyberCyan
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = testUrlInput,
                            onValueChange = { testUrlInput = it },
                            label = { Text("Pega un enlace web") },
                            placeholder = { Text("https://...") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("test_extractor_url_input")
                        )
                        OutlinedButton(
                            onClick = { onTestUrl(testUrlInput) },
                            modifier = Modifier
                                .heightIn(min = 52.dp)
                                .testTag("run_test_extractor_btn")
                        ) {
                            Icon(Icons.Filled.BugReport, contentDescription = "Probar enlace")
                        }
                    }

                    AnimatedVisibility(
                        visible = state.testResultText.isNotEmpty(),
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Text(
                            text = state.testResultText,
                            style = MaterialTheme.typography.labelMedium,
                            color = NexusPalette.EmeraldOk
                        )
                    }
                }
            }

            if (state.repos.isNotEmpty()) {
                item {
                    NexusCollapsibleCard(
                        title = "Listas agregadas",
                        subtitle = "Toca para actualizar o revisar tus enlaces",
                        icon = Icons.Filled.FolderOpen,
                        badge = "${state.repos.size}",
                        accent = NexusPalette.AmberWarn
                    ) {
                        state.repos.forEach { repo ->
                            OutlinedCard(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.outlinedCardColors(containerColor = NexusPalette.SurfaceDark),
                                border = BorderStroke(1.dp, NexusPalette.OutlineSubtle)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(repo.name.ifEmpty { repo.url }, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = "${repo.extractorCount} páginas${if (repo.lastError.isNotEmpty()) " · Error: ${repo.lastError}" else ""}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (repo.lastError.isEmpty()) NexusPalette.EmeraldOk else NexusPalette.CoralRed
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onSyncRepo(repo.url) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Filled.Sync, contentDescription = "Actualizar ${repo.name}")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Category Filter Chips
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.forEach { (key, label) ->
                        FilterChip(
                            selected = state.selectedCategory == key,
                            onClick = { onSelectCategory(key) },
                            label = { Text(label) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ext_cat_$key"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NexusPalette.RoseDorama.copy(alpha = 0.22f),
                                selectedLabelColor = NexusPalette.RoseDorama
                            )
                        )
                    }
                }
            }

            items(state.extractors, key = { it.id }) { ext ->
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .nexusHoverFocusCard(
                            shape = CardDefaults.outlinedShape,
                            focusColor = if (ext.nsfw) NexusPalette.CoralRed else NexusPalette.CyberCyan
                        )
                        .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy))
                        .testTag("extractor_card_${ext.id}"),
                    colors = CardDefaults.outlinedCardColors(containerColor = NexusPalette.CardDark),
                    border = BorderStroke(1.dp, NexusPalette.OutlineSubtle)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = ext.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = ext.category.uppercase(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (ext.nsfw) NexusPalette.CoralRed else NexusPalette.CyberCyan
                                )
                            }
                            Surface(
                                color = NexusPalette.CyberCyan.copy(alpha = 0.16f),
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, NexusPalette.CyberCyan.copy(alpha = 0.55f)),
                                modifier = Modifier.testTag("extractor_active_${ext.id}")
                            ) {
                                Text(
                                    text = "Activa",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NexusPalette.CyberCyan,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        NexusExpandableTextBox(
                            title = "Ver páginas que incluye",
                            accent = if (ext.nsfw) NexusPalette.CoralRed else NexusPalette.TextMuted
                        ) {
                            Text(
                                text = "Sitios: ${ext.domains.joinToString(", ")}\nLista: ${ext.repoUrl}",
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusPalette.TextMuted
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }

    if (showAddRepo) {
        AlertDialog(
            onDismissRequest = { showAddRepo = false },
            title = { Text("Agregar Lista de Páginas") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Pega aquí el enlace de una lista de páginas compatible con NEXUS OS.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = { repoInput = it },
                        label = { Text("Enlace (https://...)") },
                        singleLine = true,
                        modifier = Modifier.testTag("repo_url_dialog_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSyncRepo(repoInput)
                        showAddRepo = false
                    },
                    modifier = Modifier.testTag("confirm_sync_repo_btn")
                ) {
                    Text("Agregar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddRepo = false }) {
                    Text("Cancelar")
                }
            }
        )
    }
}
