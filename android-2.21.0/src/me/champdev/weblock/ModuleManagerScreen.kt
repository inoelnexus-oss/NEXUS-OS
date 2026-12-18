package me.champdev.weblock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun ModuleManagerScreen(
    state: NexusControlUiState,
    onInstallModule: (String) -> Unit,
    onInstallAll: () -> Unit,
    onUninstallModule: (String) -> Unit
) {
    val busy = state.activeModuleId != null
    val allInstalled = state.modules.isNotEmpty() && state.modules.all { it.installed }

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
                    modifier = Modifier.fillMaxWidth(),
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
                                imageVector = Icons.Filled.Memory,
                                contentDescription = "Códecs extra de video",
                                tint = NexusPalette.CyberCyan
                            )
                            Column {
                                Text(
                                    text = "Códecs Extra de Video",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Descárgalos solo si algún video no abre o no suena.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusPalette.TextMuted
                                )
                            }
                        }

                        NexusExpandableTextBox(
                            title = "Detalles de espacio y celular",
                            icon = Icons.Filled.Info,
                            accent = NexusPalette.CyberCyan
                        ) {
                            Text(
                                text = "• Tipo de procesador: ${state.primaryAbi}\n• Espacio ocupado ahora: ${state.installedDiskText}\n• Así la app pesa menos y puedes borrar los códecs cuando quieras.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusPalette.TextMuted
                            )
                        }

                        AnimatedVisibility(
                            visible = busy,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            val smoothProgress by animateFloatAsState(
                                targetValue = (state.moduleProgress.coerceIn(0, 100)) / 100f,
                                animationSpec = spring(stiffness = Spring.StiffnessLow),
                                label = "module_dl_progress"
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                InoelMascotBanner(
                                    drawableRes = R.drawable.mascot_inoel_loading,
                                    message = "Instalando códecs (${state.moduleProgress}%) · ${state.moduleProgressText}",
                                    accent = NexusPalette.CyberCyan
                                )
                                LinearProgressIndicator(
                                    progress = { smoothProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("module_download_progress"),
                                    color = NexusPalette.CyberCyan
                                )
                            }
                        }

                        if (!busy && allInstalled) {
                            InoelMascotBanner(
                                drawableRes = R.drawable.mascot_inoel_success,
                                message = "¡Todos los códecs están listos para ver sin fallos!",
                                accent = NexusPalette.EmeraldOk
                            )
                        }

                        Button(
                            onClick = onInstallAll,
                            enabled = !busy && !allInstalled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("install_all_modules_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = NexusPalette.CyberCyan)
                        ) {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (allInstalled) "Todo Instalado ✓" else "Instalar Paquete Completo",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            items(state.modules, key = { it.id }) { mod ->
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy))
                        .testTag("module_card_${mod.id}"),
                    colors = CardDefaults.outlinedCardColors(containerColor = NexusPalette.CardDark),
                    border = BorderStroke(
                        1.dp,
                        if (mod.installed) NexusPalette.EmeraldOk.copy(alpha = 0.55f) else NexusPalette.OutlineSubtle
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mod.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (mod.installed) {
                                        "Instalado (${OnDemandModules.formatBytes(mod.diskBytes)})"
                                    } else {
                                        "Tamaño aprox: ${OnDemandModules.formatBytes(mod.estimatedBytes)}"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (mod.installed) NexusPalette.EmeraldOk else NexusPalette.TextMuted
                                )
                            }
                            if (mod.installed) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Paquete instalado",
                                    tint = NexusPalette.EmeraldOk
                                )
                            }
                        }

                        NexusExpandableTextBox(
                            title = "Ver qué hace este paquete",
                            accent = if (mod.installed) NexusPalette.EmeraldOk else NexusPalette.CyberCyan
                        ) {
                            Text(
                                text = "${mod.subtitle}\nVersión: ${mod.version}",
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusPalette.TextMuted
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onInstallModule(mod.id) },
                                enabled = !busy,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("install_module_${mod.id}"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (mod.installed) NexusPalette.CardElevated else NexusPalette.ElectricBlue
                                )
                            ) {
                                Icon(Icons.Filled.CloudDownload, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (mod.installed) "Actualizar" else "Descargar")
                            }

                            if (mod.installed) {
                                OutlinedButton(
                                    onClick = { onUninstallModule(mod.id) },
                                    enabled = !busy,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("uninstall_module_${mod.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = "Borrar ${mod.title}",
                                        tint = NexusPalette.CoralRed
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}
