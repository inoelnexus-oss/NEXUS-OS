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
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Translate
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun ModuleManagerScreen(
    state: NexusControlUiState,
    onInstallModule: (String) -> Unit,
    onInstallAll: () -> Unit,
    onUninstallModule: (String) -> Unit,
    onRefreshModules: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumeTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(resumeTick) {
        onRefreshModules()
    }

    val shownModules = if (state.modules.isNotEmpty()) {
        state.modules
    } else {
        remember(resumeTick) { runCatching { OnDemandModules.catalog(context) }.getOrDefault(emptyList()) }
    }
    val busy = state.activeModuleId != null
    val allInstalled = shownModules.isNotEmpty() && shownModules.all { it.installed }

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
                        .nexusHoverFocusCard(shape = CardDefaults.elevatedShape, focusColor = NexusPalette.CyberCyan),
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
                                contentDescription = "Módulos integrados",
                                tint = NexusPalette.CyberCyan
                            )
                            Column {
                                Text(
                                    text = "Módulos integrados",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${state.primaryAbi} · ${state.installedDiskText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusPalette.TextMuted
                                )
                            }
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
                                    message = "${state.moduleProgress}% · ${state.moduleProgressText}",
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
                                message = "VLC, FFmpeg y Traducción integrados",
                                accent = NexusPalette.EmeraldOk
                            )
                        }

                        Button(
                            onClick = onInstallAll,
                            enabled = !busy && !allInstalled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                .testTag("install_all_modules_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = NexusPalette.CyberCyan)
                        ) {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (allInstalled) "Todo instalado ✓" else "Descargar todo",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            items(shownModules, key = { it.id }) { mod ->
                val hasPartial = !mod.installed && (mod.partialBytes > 0L || mod.diskBytes > 0L)
                val canDelete = mod.installed || mod.hasAnyData()
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .nexusHoverFocusCard(
                            shape = CardDefaults.outlinedShape,
                            focusColor = when {
                                mod.installed -> NexusPalette.EmeraldOk
                                hasPartial -> NexusPalette.AmberWarn
                                else -> NexusPalette.CyberCyan
                            }
                        )
                        .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy))
                        .testTag("module_card_${mod.id}"),
                    colors = CardDefaults.outlinedCardColors(containerColor = NexusPalette.CardDark),
                    border = BorderStroke(
                        1.dp,
                        when {
                            mod.installed -> NexusPalette.EmeraldOk.copy(alpha = 0.55f)
                            hasPartial -> NexusPalette.AmberWarn.copy(alpha = 0.6f)
                            else -> NexusPalette.OutlineSubtle
                        }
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
                                    text = when {
                                        mod.installed ->
                                            "Instalado · ${OnDemandModules.formatBytes(mod.diskBytes)}"
                                        hasPartial ->
                                            "Descarga parcial: ${mod.downloadedPercent}% · ${OnDemandModules.formatBytes(mod.partialBytes + mod.diskBytes)}"
                                        else ->
                                            "~${OnDemandModules.formatBytes(mod.estimatedBytes)} · ${mod.version}"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = when {
                                        mod.installed -> NexusPalette.EmeraldOk
                                        hasPartial -> NexusPalette.AmberWarn
                                        else -> NexusPalette.TextMuted
                                    }
                                )
                                Text(
                                    text = mod.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusPalette.TextMuted
                                )
                            }
                            if (mod.installed) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Instalado",
                                    tint = NexusPalette.EmeraldOk
                                )
                            }
                        }

                        if (hasPartial && !(busy && state.activeModuleId == mod.id)) {
                            LinearProgressIndicator(
                                progress = { (mod.downloadedPercent.coerceIn(1, 99)) / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("partial_progress_${mod.id}"),
                                color = NexusPalette.AmberWarn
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
                                    .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                    .testTag("install_module_${mod.id}"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = when {
                                        mod.installed -> NexusPalette.CardElevated
                                        hasPartial -> NexusPalette.AmberWarn
                                        else -> NexusPalette.ElectricBlue
                                    },
                                    contentColor = if (hasPartial && !mod.installed) Color(0xFF0B1120) else Color.White
                                )
                            ) {
                                Icon(Icons.Filled.CloudDownload, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    when {
                                        mod.installed -> "Reinstalar"
                                        hasPartial -> "Reanudar (${mod.downloadedPercent}%)"
                                        else -> "Descargar"
                                    }
                                )
                            }

                            if (mod.id == OnDemandModules.MOD_TRANSLATE) {
                                OutlinedButton(
                                    onClick = {
                                        val act = context as? android.app.Activity ?: return@OutlinedButton
                                        val search = android.widget.EditText(act).apply {
                                            hint = "Buscar idioma (100 disponibles)…"
                                            setSingleLine(true)
                                        }
                                        val lv = android.widget.ListView(act)
                                        val shown = ArrayList<AppLanguages.LangInfo>()
                                        val labels = ArrayList<String>()
                                        val adapter = android.widget.ArrayAdapter(
                                            act, android.R.layout.simple_list_item_1, labels
                                        )
                                        lv.adapter = adapter
                                        fun fill(q: String) {
                                            shown.clear()
                                            labels.clear()
                                            val cur = App.selectedLanguageTag()
                                            for (li in AppLanguages.filter(q)) {
                                                shown.add(li)
                                                val ok = OnDemandModules.hasTranslationPack(act, li.translateCode)
                                                val mark = buildString {
                                                    if (ok) append(" [✓]")
                                                    if (li.bcp47.equals(cur, ignoreCase = true)) append(" ★")
                                                }
                                                labels.add(li.displayLabel() + mark)
                                            }
                                            adapter.notifyDataSetChanged()
                                        }
                                        fill("")
                                        search.addTextChangedListener(object : android.text.TextWatcher {
                                            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                                            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                                                fill(s?.toString() ?: "")
                                            }
                                            override fun afterTextChanged(s: android.text.Editable?) {}
                                        })
                                        val box = android.widget.LinearLayout(act).apply {
                                            orientation = android.widget.LinearLayout.VERTICAL
                                            val p = (16 * resources.displayMetrics.density).toInt()
                                            setPadding(p, p / 2, p, 0)
                                            addView(search)
                                            addView(lv, android.widget.LinearLayout.LayoutParams(-1, (360 * resources.displayMetrics.density).toInt()))
                                        }
                                        val dlg = android.app.AlertDialog.Builder(act)
                                            .setTitle("Idioma del paquete (100)")
                                            .setView(box)
                                            .setNegativeButton(android.R.string.cancel, null)
                                            .create()
                                        lv.setOnItemClickListener { _, _, pos, _ ->
                                            val li = shown.getOrNull(pos) ?: return@setOnItemClickListener
                                            dlg.dismiss()
                                            App.setSelectedLanguage(li.bcp47)
                                            onInstallModule(OnDemandModules.MOD_TRANSLATE)
                                        }
                                        dlg.show()
                                    },
                                    enabled = !busy,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("pick_translate_lang_btn")
                                ) {
                                    Icon(Icons.Filled.Translate, contentDescription = "Elegir idioma")
                                }
                            }

                            if (canDelete) {
                                OutlinedButton(
                                    onClick = { onUninstallModule(mod.id) },
                                    enabled = !busy,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .nexusTvFocusBorder(
                                            shape = RoundedCornerShape(24.dp),
                                            focusColor = NexusPalette.CoralRed
                                        )
                                        .testTag("uninstall_module_${mod.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = if (mod.installed) "Borrar ${mod.title}" else "Eliminar descarga parcial de ${mod.title}",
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
