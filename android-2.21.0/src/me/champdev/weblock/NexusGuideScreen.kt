package me.champdev.weblock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LiveTv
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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
                title = "Inicio y Botones",
                badge = "Básico",
                accent = Color(0xFF38BDF8),
                icon = Icons.Filled.LiveTv,
                summary = "Dónde encontrar películas, series, anime, doramas y canales.",
                bullets = listOf(
                    "Arriba cambias entre Películas, Series, Anime, Doramas, Mangas y TV en vivo.",
                    "El menú lateral abre rápido Buscar, YouTube, Descargas, VIP y esta Guía.",
                    "En cada película o serie puedes escribir comentarios cortos con texto y emojis."
                )
            ),
            GuideSection(
                title = "Buscar de Todo y Cancelar",
                badge = "Buscar",
                accent = Color(0xFF818CF8),
                icon = Icons.Filled.Search,
                summary = "Busca en todos lados a la vez y para la búsqueda cuando quieras.",
                bullets = listOf(
                    "Busca torrents, mangas, películas, series, animes, doramas, canales TV y videos de YouTube.",
                    "Si tarda o ya encontraste lo que querías, toca la X para cancelar al instante."
                )
            ),
            GuideSection(
                title = "Idioma Automático",
                badge = detectedLang,
                accent = Color(0xFF34D399),
                icon = Icons.Filled.Language,
                summary = "La app detecta tu idioma ($detectedLang) para ponerlo primero.",
                bullets = listOf(
                    "Al buscar enlaces, muestra arriba los que están en tu idioma.",
                    "Cuando pones un video, elige primero el audio o subtítulo en tu idioma."
                )
            ),
            GuideSection(
                title = "YouTube Sin Anuncios",
                badge = "Videos",
                accent = Color(0xFFEF4444),
                icon = Icons.Filled.PlayCircleOutline,
                summary = "Mira y descarga videos o música de YouTube sin comerciales.",
                bullets = listOf(
                    "Descarga video o solo audio directo a tu teléfono.",
                    "Si quieres, puedes conectar tu cuenta de YouTube para ver tus canales guardados."
                )
            ),
            GuideSection(
                title = "Tu Perfil y Foto",
                badge = "0 MB",
                accent = Color(0xFF2DD4BF),
                icon = Icons.Filled.Badge,
                summary = "Guarda tu nombre, edad y foto por enlace sin gastar memoria.",
                bullets = listOf(
                    "Solo se guarda tu nombre, apodo, edad, descripción, listas, sitios y ajustes.",
                    "Tu foto se pone pegando un enlace http/https, así no ocupa espacio en tu celular.",
                    "Cada perfil tiene un código ID único que puedes copiar con un toque."
                )
            ),
            GuideSection(
                title = "Descargas y Velocidad",
                badge = "Rápido",
                accent = Color(0xFFF59E0B),
                icon = Icons.Filled.CloudDownload,
                summary = "Baja películas, capítulos, torrents o videos de YouTube.",
                bullets = listOf(
                    "Plan Gratis: hasta 2 descargas al mismo tiempo y máximo 50 MB/s.",
                    "Plan VIP: hasta 12 descargas al mismo tiempo y velocidad sin límite."
                )
            ),
            GuideSection(
                title = "Salas para Ver con Amigos",
                badge = "En Vivo",
                accent = Color(0xFF818CF8),
                icon = Icons.Filled.LiveTv,
                summary = "Miren la misma película al mismo tiempo con chat en vivo.",
                bullets = listOf(
                    "Crea una sala pública o privada y pasa el código a tus amigos.",
                    "Cuando el dueño pausa o adelanta, a todos se les mueve igual.",
                    "El chat es solo texto y emojis, y se borra al salir."
                )
            ),
            GuideSection(
                title = "Plan Nexus VIP (10.00 USDT / mes)",
                badge = "VIP",
                accent = Color(0xFFFBBF24),
                icon = Icons.Filled.WorkspacePremium,
                summary = "Desbloquea todo el poder de la app por un mes.",
                bullets = listOf(
                    "Hasta 12 descargas al mismo tiempo (Gratis: 2).",
                    "Velocidad sin límite (Gratis: máximo 50 MB/s).",
                    "Videos y torrents en 4K (Gratis: hasta HD 1080p).",
                    "Bloqueo extra con PIN, patrón o huella en perfiles de adultos.",
                    "Colores, bordes, brillos y medallas exclusivas en tu perfil."
                )
            ),
            GuideSection(
                title = "Nivel Dios (∞)",
                badge = "∞ Admin",
                accent = Color(0xFFC084FC),
                icon = Icons.Filled.AllInclusive,
                summary = "Rango especial con el símbolo ∞ para cuentas dueñas.",
                bullets = listOf(
                    "Tiene todo el VIP desbloqueado para siempre sin pagar.",
                    "Puede darle VIP gratis a cualquier usuario escribiendo su ID o correo."
                )
            ),
            GuideSection(
                title = "Tu Cuenta Gratis",
                badge = "Segura",
                accent = Color(0xFF60A5FA),
                icon = Icons.Filled.ChatBubbleOutline,
                summary = "Inicia sesión para entrar a la app. Comprar VIP es opcional.",
                bullets = listOf(
                    "Con tu cuenta gratis ya puedes buscar de todo, ver en HD, usar YouTube y comentar.",
                    "Solo el servidor confirma pagos o regalos VIP para que nadie haga trampa."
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.mascot_inoel_happy),
                                contentDescription = "Inoel Nexus",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(62.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Guía Fácil de NEXUS OS",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = when {
                                        isGod -> "Inoel Nexus · ∞ Nivel Dios · Todo desbloqueado"
                                        isVip -> "Inoel Nexus · 👑 VIP activo (12 descargas · Sin límite)"
                                        else -> "Inoel Nexus · Plan Gratis (2 descargas · 50 MB/s) · $detectedLang"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isVip) NexusPalette.EmeraldOk else MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Text(
                            text = "Toca cualquier apartado con la flecha > para abrir y leer cómo funciona.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            itemsIndexed(sections) { index, sec ->
                var visible by remember { mutableStateOf(false) }
                var expanded by rememberSaveable(sec.title) { mutableStateOf(false) }
                val chevronRotation by animateFloatAsState(
                    targetValue = if (expanded) 90f else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "guide_chevron_rot"
                )
                LaunchedEffect(Unit) {
                    delay((index.coerceAtMost(6) * 24).toLong())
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
                        border = BorderStroke(1.dp, sec.accent.copy(alpha = if (expanded) 0.55f else 0.35f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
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
                                            style = MaterialTheme.typography.labelSmall,
                                            color = sec.accent
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = if (expanded) "Guardar texto" else "Mostrar texto",
                                        tint = sec.accent,
                                        modifier = Modifier
                                            .size(22.dp)
                                            .rotate(chevronRotation)
                                    )
                                }
                            }
                            Text(
                                text = sec.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            AnimatedVisibility(
                                visible = expanded,
                                enter = fadeIn(tween(180)) + expandVertically(),
                                exit = fadeOut(tween(140)) + shrinkVertically()
                            ) {
                                Column(
                                    modifier = Modifier.padding(top = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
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
                                                color = MaterialTheme.colorScheme.onSurface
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
