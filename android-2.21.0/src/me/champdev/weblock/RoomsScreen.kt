package me.champdev.weblock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pantalla Compose Material 3 para Salas de Watch Party sincronizadas:
 * - Listado de Salas Públicas (`is_public = true`, ordenadas por `updated_at DESC`).
 * - Mis Salas / Privadas.
 * - Unión por código o enlace (`nexusos://sala/{code}` / `https://nexusos.app/sala/{code}`).
 * - Creación de sala pública o privada con título, descripción, URL de video y episodios opcionales.
 */
@Composable
fun RoomsScreen(
    state: NexusControlUiState,
    onRefreshRooms: () -> Unit,
    onCreateRoom: (String, String, String, List<WatchRoomEpisode>, Boolean) -> Unit,
    onJoinByCode: (String) -> Unit,
    onJoinById: (String) -> Unit,
    onDeleteRoom: (String) -> Unit,
    onOpenRoomPlayer: (WatchRoom) -> Unit,
    onConsumeJoinedRoom: () -> Unit
) {
    val context = LocalContext.current
    val currentUid = (state.vipState as? VipStatusState.Loaded)?.account?.userId
        ?: NhostVipManager.currentUserId(context)
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var inviteInput by rememberSaveable { mutableStateOf("") }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefreshRooms()
    }

    LaunchedEffect(state.activeJoinedRoom) {
        val joined = state.activeJoinedRoom
        if (joined != null) {
            onConsumeJoinedRoom()
            onOpenRoomPlayer(joined)
        }
    }

    val roomsToShow = if (selectedTab == 0) state.publicRooms else state.myRooms

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Groups,
                                    contentDescription = "Salas Watch Party",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(30.dp)
                                )
                                Column {
                                    Text(
                                        text = "Salas Nexus · Ver Juntos en Vivo",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Sincroniza reproducción, episodios y chat en vivo efímero.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(
                                onClick = onRefreshRooms,
                                enabled = !state.roomsBusy,
                                modifier = Modifier.testTag("rooms_refresh_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Actualizar salas"
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = inviteInput,
                                onValueChange = { inviteInput = it },
                                label = { Text("Código o enlace (nexusos://sala/...)") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("rooms_invite_input")
                            )
                            Button(
                                onClick = { onJoinByCode(inviteInput) },
                                enabled = !state.roomsBusy && inviteInput.isNotBlank(),
                                modifier = Modifier
                                    .heightIn(min = 52.dp)
                                    .testTag("rooms_join_code_btn")
                            ) {
                                Text("Unirse")
                            }
                        }

                        AnimatedVisibility(
                            visible = state.roomsBusy,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = "Sincronizando salas con Nexus OS…",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }

                        if (state.roomsMessage.isNotBlank()) {
                            Text(
                                text = state.roomsMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        leadingIcon = { Icon(Icons.Filled.Public, contentDescription = null) },
                        label = { Text("Salas Públicas (${state.publicRooms.size})") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("rooms_tab_public")
                    )
                    FilterChip(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        label = { Text("Mis Salas (${state.myRooms.size})") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("rooms_tab_mine")
                    )
                }
            }

            if (roomsToShow.isEmpty()) {
                item {
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (selectedTab == 0) "No hay salas públicas activas aún" else "Aún no creaste ni te uniste a ninguna sala",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Toca el botón «+ Crear Sala» abajo para iniciar una sala pública o privada con tus episodios o película.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(roomsToShow, key = { it.id }) { room ->
                    WatchRoomCard(
                        room = room,
                        isHost = currentUid.isNotBlank() && room.hostUserId == currentUid,
                        busy = state.roomsBusy,
                        onEnter = { onJoinById(room.id) },
                        onDelete = { onDeleteRoom(room.id) },
                        onCopyInvite = {
                            val (deepLink, httpsLink) = WatchRoomsManager.buildShareLinks(room.inviteCode)
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Enlace Sala Nexus", "$deepLink\n$httpsLink"))
                            Toast.makeText(context, "Enlace de sala copiado (${room.inviteCode})", Toast.LENGTH_SHORT).show()
                        },
                        onShareInvite = {
                            val (deepLink, httpsLink) = WatchRoomsManager.buildShareLinks(room.inviteCode)
                            val shareText = "Únete a mi sala «${room.title}» en Nexus OS:\n$httpsLink\nEnlace directo: $deepLink\nCódigo: ${room.inviteCode}"
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareText)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Invitar a sala"))
                        }
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = { showCreateDialog = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
                .testTag("rooms_create_fab")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Crear sala")
                Text("Crear Sala", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (showCreateDialog) {
        CreateWatchRoomDialog(
            busy = state.roomsBusy,
            onDismiss = { showCreateDialog = false },
            onConfirm = { title, desc, videoUrl, episodes, isPublic ->
                showCreateDialog = false
                onCreateRoom(title, desc, videoUrl, episodes, isPublic)
            }
        )
    }
}

@Composable
private fun WatchRoomCard(
    room: WatchRoom,
    isHost: Boolean,
    busy: Boolean,
    onEnter: () -> Unit,
    onDelete: () -> Unit,
    onCopyInvite: () -> Unit,
    onShareInvite: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = room.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (room.description.isNotBlank()) {
                        Text(
                            text = room.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (room.isPublic) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else NexusPalette.AmberWarn.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = if (room.isPublic) "Pública" else "Privada",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (room.isPublic) MaterialTheme.colorScheme.primary else NexusPalette.AmberWarn,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            val epBadge = if (room.episodeList.isNotEmpty()) {
                "Episodio ${room.currentEpisodeIndex + 1}/${room.episodeList.size} (${room.activeEpisodeTitle()})"
            } else {
                "Video único"
            }
            Text(
                text = "$epBadge · Código: ${room.inviteCode} · ${if (room.isPlaying) "▶ En vivo" else "⏸ En pausa"}${if (isHost) " · Eres Anfitrión" else ""}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onEnter,
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Entrar y Ver")
                }
                IconButton(onClick = onCopyInvite) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copiar enlace de sala")
                }
                IconButton(onClick = onShareInvite) {
                    Icon(Icons.Filled.Share, contentDescription = "Compartir sala")
                }
                if (isHost) {
                    IconButton(onClick = onDelete, enabled = !busy) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "Eliminar sala",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateWatchRoomDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, String, String, List<WatchRoomEpisode>, Boolean) -> Unit
) {
    var title by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var videoUrl by rememberSaveable { mutableStateOf("") }
    var extraEpisodesText by rememberSaveable { mutableStateOf("") }
    var isPublic by rememberSaveable { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Crear Sala Watch Party") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Título de la sala") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("create_room_title_input")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Descripción (opcional)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = videoUrl,
                    onValueChange = { videoUrl = it },
                    label = { Text("URL principal del video (MP4 / HLS / Stream)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("create_room_url_input")
                )
                OutlinedTextField(
                    value = extraEpisodesText,
                    onValueChange = { extraEpisodesText = it },
                    label = { Text("Lista de episodios (opcional: 1 URL por línea o JSON)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isPublic) "Sala Pública (visible en listado)" else "Sala Privada (solo enlace/código)",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = "Siempre incluye enlace único de invitación",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = isPublic, onCheckedChange = { isPublic = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val eps = parseEpisodeListInput(extraEpisodesText, videoUrl)
                    onConfirm(title, description, videoUrl, eps, isPublic)
                },
                enabled = !busy && title.isNotBlank() && (videoUrl.isNotBlank() || extraEpisodesText.isNotBlank()),
                modifier = Modifier.testTag("create_room_confirm_btn")
            ) {
                Text("Crear Sala")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}

private fun parseEpisodeListInput(raw: String, primaryUrl: String): List<WatchRoomEpisode> {
    val clean = raw.trim()
    if (clean.isEmpty()) return emptyList()
    if (clean.startsWith("[")) {
        val parsed = runCatching {
            val arr = JSONArray(clean)
            buildList {
                for (i in 0 until arr.length()) {
                    when (val el = arr.opt(i)) {
                        is JSONObject -> {
                            val u = el.optString("url", "").trim()
                            if (u.isNotEmpty()) {
                                add(
                                    WatchRoomEpisode(
                                        title = el.optString("title", "Episodio ${i + 1}"),
                                        url = u,
                                        season = el.optInt("season", 1),
                                        episode = el.optInt("episode", i + 1)
                                    )
                                )
                            }
                        }
                        is String -> if (el.isNotBlank()) add(WatchRoomEpisode("Episodio ${i + 1}", el.trim(), 1, i + 1))
                    }
                }
            }
        }.getOrNull()
        if (!parsed.isNullOrEmpty()) return parsed
    }
    val lines = clean.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val out = mutableListOf<WatchRoomEpisode>()
    if (primaryUrl.isNotBlank() && lines.none { it == primaryUrl.trim() }) {
        out.add(WatchRoomEpisode("Episodio 1", primaryUrl.trim(), 1, 1))
    }
    lines.forEachIndexed { idx, line ->
        out.add(WatchRoomEpisode("Episodio ${out.size + 1}", line, 1, out.size + 1))
    }
    return out
}
