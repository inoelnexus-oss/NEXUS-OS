package me.champdev.weblock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private data class GuideSection(
    val title: String,
    val badge: String,
    val accent: Color,
    val icon: ImageVector,
    val summary: String,
    val bullets: List<String>
)

@Composable
fun NexusGuideScreen() {
    val context = LocalContext.current
    val detectedLang = remember { NexusVipEntitlements.detectedUserLanguageDisplay(context) }
    val isVip = NexusVipEntitlements.isVipUnlocked(context)
    val isGod = NexusVipEntitlements.isGodModeActive(context)

    val sections = remember(detectedLang) {
        listOf(
            GuideSection(
                title = "Inicio, Catálogo, TV/IPTV y Barra Multifunciones",
                badge = "Navegación",
                accent = Color(0xFF38BDF8),
                icon = Icons.Filled.LiveTv,
                summary = "Todo el entretenimiento reunido con diseño rápido para pantalla táctil y Android TV.",
                bullets = listOf(
                    "Pestañas y Catálogo: Películas, Series, Anime, Doramas, Mangas/Manhwas, TV en vivo e IPTV.",
                    "Barra deslizable multifunciones: acceso en un toque a Búsqueda Universal, YouTube Sin Anuncios, Navegador Web, Zona +18 (con bloqueo), Descargas, Nexus VIP y esta Guía.",
                    "Comentarios por contenido: en cada película, serie, anime o dorama puedes dejar comentarios de solo texto y emojis (normales o especiales, sin fotos)."
                )
            ),
            GuideSection(
                title = "Búsqueda Universal + Cancelar en 1 Toque",
                badge = "Motor Total",
                accent = Color(0xFF818CF8),
                icon = Icons.Filled.Search,
                summary = "Encuentra resultados de todas las fuentes a la vez y detén cualquier búsqueda automática cuando quieras.",
                bullets = listOf(
                    "Torrents de todas las fuentes: Addons de Stremio, proveedores de Seanime, Repositorios Kodi/Repos, Knaben, Nyaa, YTS, Torrents-CSV y Apibay.",
                    "Catálogo y Multimedia: Películas, Series, Animes, Doramas, Mangas, TV & IPTV, Streams directos, Addons JavaScript, videos de YouTube, historial y sitios guardados.",
                    "Botón ✕ Cancelar: tanto la Búsqueda Universal como la búsqueda automática de streams, torrents o episodios pueden cancelarse al instante."
                )
            ),
            GuideSection(
                title = "Detección Automática de Idioma",
                badge = detectedLang,
                accent = Color(0xFF34D399),
                icon = Icons.Filled.Language,
                summary = "Nexus OS detecta automáticamente el idioma de tu dispositivo ($detectedLang) al abrir o reproducir contenido.",
                bullets = listOf(
                    "Prioridad en streams y torrents: ordena primero las opciones en tu idioma (ej. Latino, Español, Castellano, Dual Audio o subtítulos compatibles).",
                    "Reproductor inteligente: al iniciar una película, serie, anime o dorama, prioriza la pista de audio y subtítulos que coinciden con tu idioma."
                )
            ),
            GuideSection(
                title = "YouTube Integrado Sin Anuncios",
                badge = "Motor Nativo",
                accent = Color(0xFFEF4444),
                icon = Icons.Filled.PlayCircleOutline,
                summary = "Explora, reproduce y descarga videos o audio real de YouTube sin anuncios desde la barra deslizable.",
                bullets = listOf(
                    "Descargas reales MP4/M4A/WebM sin errores de códec ni de servidor.",
                    "Vinculación opcional de canal de YouTube/Google: puedes ver y descargar cualquier video con tu cuenta Nexus OS, o vincular tu canal para suscripciones e historial."
                )
            ),
            GuideSection(
                title = "Perfiles Ligeros, Foto por URL y Código ID Único",
                badge = "0 MB en Disco",
                accent = Color(0xFF2DD4BF),
                icon = Icons.Filled.Badge,
                summary = "Cada perfil se crea con identificador único (NX-XXXXXX) y admite foto de perfil mediante enlace URL sin guardar archivos en el teléfono.",
                bullets = listOf(
                    "Datos del perfil: Nombre, Apodo, Edad, Descripción, enlace URL de foto de perfil (opcional), Mis Listas, Sitios Guardados y Configuraciones.",
                    "Sin espacio desperdiciado: las fotos se cargan solo por enlace http/https en memoria RAM y nunca se almacenan imágenes en disco.",
                    "ID copiable: comparte tu ID (NX-XXXXXX o ID de cuenta) fácilmente con un toque."
                )
            ),
            GuideSection(
                title = "Hilos y Velocidad de Descarga: Free (50 MB/s) vs VIP (Ilimitada)",
                badge = "Turbo",
                accent = Color(0xFFF59E0B),
                icon = Icons.Filled.CloudDownload,
                summary = "Administra múltiples descargas paralelas de películas, capítulos, torrents o videos de YouTube.",
                bullets = listOf(
                    "Plan Gratis: hasta 2 hilos simultáneos y velocidad de descarga limitada a 50 MB/s.",
                    "Plan Nexus VIP: hasta 12 hilos simultáneos (ajustable de 3 a 12) y conexión sin límite de velocidad."
                )
            ),
            GuideSection(
                title = "Salas de Cine Sincronizadas (Watch Party + Chat)",
                badge = "En Vivo",
                accent = Color(0xFF818CF8),
                icon = Icons.Filled.LiveTv,
                summary = "Mira películas o series al mismo tiempo con amigos desde la pestaña Salas de la barra deslizable.",
                bullets = listOf(
                    "Salas Públicas y Privadas: crea una sala pública visible para todos o privada con enlace nexusos://sala/{codigo}.",
                    "Sincronización del Anfitrión: Play, Pausa, Seek (±1s) y salto automático al siguiente episodio.",
                    "Chat Efímero en Tiempo Real: solo texto y emojis (máx 500 caracteres, sin fotos), desaparece al salir."
                )
            ),
            GuideSection(
                title = "Plan Nexus VIP · 10.00 USDT / mes (BEP-20)",
                badge = "VIP",
                accent = Color(0xFFFBBF24),
                icon = Icons.Filled.WorkspacePremium,
                summary = "Membresía mensual pagada en USDT red BEP-20 (BSC) desde cualquier billetera, verificada automáticamente en el servidor de Nexus OS.",
                bullets = listOf(
                    "⚡ Hasta 12 hilos simultáneos de descarga (Gratis: máximo 2).",
                    "🚀 Velocidad de descarga ilimitada en videos, YouTube y torrents (Gratis: máximo 50 MB/s).",
                    "🎬 Contenido y torrents en 4K / UHD y superior (Gratis: máximo HD 1080p).",
                    "🛡️ Protección parental avanzada para perfiles de adultos: PIN + Patrón 3x3 + Huella biométrica.",
                    "👑 Insignias exclusivas en perfiles y comentarios.",
                    "🎨 Temas tecnológicos futuristas y Personalización visual libre (colores, brillos y bordes)."
                )
            ),
            GuideSection(
                title = "Nivel Dios (∞) · Gestión VIP Gratuita",
                badge = "∞ Admin",
                accent = Color(0xFFC084FC),
                icon = Icons.Filled.AllInclusive,
                summary = "Rango especial identificado con el símbolo ∞ para las cuentas maestras autorizadas.",
                bullets = listOf(
                    "Acceso permanente a todas las ventajas de Nexus VIP sin costo.",
                    "Panel exclusivo Nivel Dios (∞) para activar o revocar Nexus VIP gratis a cualquier usuario mediante su ID, código NX o correo por el tiempo elegido (7d, 30d, 90d, 1 año o ∞)."
                )
            ),
            GuideSection(
                title = "Cuenta Nexus OS y Privacidad",
                badge = "VIP Opcional",
                accent = Color(0xFF60A5FA),
                icon = Icons.Filled.ChatBubbleOutline,
                summary = "Inicia sesión o crea tu cuenta en Nexus OS para entrar a la app y disfrutar todo el contenido; comprar Nexus VIP es opcional.",
                bullets = listOf(
                    "Tu cuenta gratuita en Nexus OS te da acceso completo a reproducción HD, búsqueda universal, YouTube sin anuncios, TV/IPTV y comentarios.",
                    "La app nunca escribe directamente tu estado VIP: solo el servidor de Nexus OS verifica pagos USDT BEP-20 o asignaciones oficiales."
                )
            )
        )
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
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MenuBook,
                                contentDescription = "Guía de Nexus OS",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column {
                                Text(
                                    text = "GUÍA COMPLETA DE NEXUS OS",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = when {
                                        isGod -> "Estado actual: ∞ Nivel Dios · Velocidad Ilimitada · Todo desbloqueado"
                                        isVip -> "Estado actual: 👑 Nexus VIP activo (12 hilos · Ilimitada · 4K+)"
                                        else -> "Estado actual: Plan Gratis (2 hilos · máx 50 MB/s · HD 1080p) · Idioma: $detectedLang"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isVip) NexusPalette.EmeraldOk else MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Text(
                            text = "Manual interactivo con cada función de la aplicación, búsqueda multirepositorio, descargas de YouTube sin anuncios, perfiles ligeros con foto por enlace URL y beneficios de Nexus VIP.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            itemsIndexed(sections) { index, sec ->
                var visible by remember { mutableStateOf(false) }
                var expanded by remember { mutableStateOf(true) }
                val chevronRotation by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "guide_chevron_rot"
                )
                LaunchedEffect(Unit) {
                    delay((index.coerceAtMost(6) * 28).toLong())
                    visible = true
                }
                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(tween(220)) + slideInVertically(
                        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy),
                        initialOffsetY = { it / 6 }
                    )
                ) {
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy))
                            .clickable { expanded = !expanded },
                        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = BorderStroke(1.dp, sec.accent.copy(alpha = 0.45f))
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
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = sec.icon,
                                        contentDescription = sec.title,
                                        tint = sec.accent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = sec.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = sec.accent.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = sec.badge,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = sec.accent
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Filled.ExpandMore,
                                        contentDescription = if (expanded) "Contraer sección" else "Expandir sección",
                                        tint = sec.accent,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .rotate(chevronRotation)
                                    )
                                }
                            }
                            Text(
                                text = sec.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            AnimatedVisibility(
                                visible = expanded,
                                enter = fadeIn() + expandVertically(),
                                exit = shrinkVertically()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    sec.bullets.forEach { bullet ->
                                        Row(
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.AutoAwesome,
                                                contentDescription = null,
                                                tint = sec.accent,
                                                modifier = Modifier
                                                    .padding(top = 3.dp)
                                                    .size(14.dp)
                                            )
                                            Text(
                                                text = bullet,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
