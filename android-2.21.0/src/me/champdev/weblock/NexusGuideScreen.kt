package me.champdev.weblock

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CloudDownload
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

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
                    "Barra deslizable multifunciones: acceso en un toque a Búsqueda Universal, YouTube NewPipe, Navegador Web, Zona +18 (con bloqueo), Descargas, Nexus VIP y esta Guía.",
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
                title = "YouTube Integrado (Motor NewPipe)",
                badge = "Sin Login Obligatorio",
                accent = Color(0xFFEF4444),
                icon = Icons.Filled.PlayCircleOutline,
                summary = "Explora, reproduce y descarga videos o audio real de YouTube con estilo moderno tipo NewPipe desde la barra deslizable.",
                bullets = listOf(
                    "Descargas reales MP4/M4A/WebM sin errores de códec ni de servidor.",
                    "Cuenta opcional: puedes ver y descargar cualquier video sin iniciar sesión, o iniciar sesión con Google de forma opcional para tus suscripciones e historial."
                )
            ),
            GuideSection(
                title = "Perfiles Ligeros y Código ID Único",
                badge = "0 MB en Fotos",
                accent = Color(0xFF2DD4BF),
                icon = Icons.Filled.Badge,
                summary = "Cada perfil se crea con identificador único (NX-XXXXXX) sin guardar imágenes ni archivos pesados.",
                bullets = listOf(
                    "Datos del perfil: Nombre, Apodo, Edad, Descripción, Mis Listas, Sitios Guardados y Configuraciones.",
                    "Sin espacio desperdiciado: no guarda fotos ni avatares descargados en disco; solo usa iconos integrados ultra ligeros.",
                    "ID copiable: comparte tu ID (NX-XXXXXX o ID de cuenta) fácilmente con un toque."
                )
            ),
            GuideSection(
                title = "Hilos de Descarga: Gratis (2) vs Nexus VIP (12)",
                badge = "Acelerador",
                accent = Color(0xFFF59E0B),
                icon = Icons.Filled.CloudDownload,
                summary = "Administra múltiples descargas paralelas de películas, capítulos, torrents o videos de YouTube.",
                bullets = listOf(
                    "Plan Gratis: hasta 2 descargas simultáneas sin límite de uso ni registro obligatorio.",
                    "Plan Nexus VIP: hasta 12 hilos simultáneos al mismo tiempo (ajustable de 3 a 12 desde Descargas)."
                )
            ),
            GuideSection(
                title = "Plan Nexus VIP · 7.00 USDT / mes (BEP-20)",
                badge = "VIP",
                accent = Color(0xFFFBBF24),
                icon = Icons.Filled.WorkspacePremium,
                summary = "Membresía mensual pagada en USDT red BEP-20 (BSC) desde cualquier billetera, verificada automáticamente en Appwrite.",
                bullets = listOf(
                    "⚡ Hasta 12 hilos simultáneos de descarga (Gratis: máximo 2).",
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
                title = "Cuenta Opcional y Privacidad",
                badge = "Libre",
                accent = Color(0xFF60A5FA),
                icon = Icons.Filled.ChatBubbleOutline,
                summary = "Usa Nexus OS como prefieras: todo funciona al instante sin crear cuenta, o inicia sesión gratis para sincronizar VIP y comentarios.",
                bullets = listOf(
                    "Las cuentas gratuitas tienen exactamente los mismos derechos de reproducción HD, comentarios, YouTube y búsqueda que un usuario invitado.",
                    "La app nunca escribe directamente tu estado VIP: solo Appwrite verifica pagos o asignaciones del servidor."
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
                                        isGod -> "Estado actual: ∞ Nivel Dios · Todo desbloqueado"
                                        isVip -> "Estado actual: 👑 Nexus VIP activo (12 hilos · 4K+)"
                                        else -> "Estado actual: Plan Gratis (2 hilos · HD 1080p) · Idioma: $detectedLang"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isVip) NexusPalette.EmeraldOk else MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Text(
                            text = "Manual interactivo con cada función de la aplicación, búsqueda multirepositorio, descargas NewPipe, perfiles ligeros sin fotos y beneficios de Nexus VIP.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            items(sections) { sec ->
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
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
                        }
                        Text(
                            text = sec.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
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

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
