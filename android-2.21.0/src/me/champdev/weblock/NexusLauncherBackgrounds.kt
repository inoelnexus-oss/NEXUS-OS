package me.champdev.weblock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Copies a user-picked image/video URI from Photo Picker into internal storage so it keeps
 * working after reboot or process death without requiring broad storage permissions.
 */
suspend fun copyPickedMediaToInternal(
    ctx: Context,
    uri: Uri,
    prefix: String,
    defaultExt: String
): Result<File> = withContext(Dispatchers.IO) {
    runCatching {
        val dir = File(ctx.filesDir, "launcher_media").apply { mkdirs() }
        val mime = ctx.contentResolver.getType(uri).orEmpty().lowercase()
        val ext = when {
            mime.contains("mp4") -> ".mp4"
            mime.contains("webm") -> ".webm"
            mime.contains("mkv") -> ".mkv"
            mime.contains("png") -> ".png"
            mime.contains("webp") -> ".webp"
            mime.contains("jpeg") || mime.contains("jpg") -> ".jpg"
            else -> defaultExt
        }
        val dest = File(dir, "${prefix}_${System.currentTimeMillis()}$ext")
        val ins = ctx.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("No se pudo leer el archivo seleccionado")
        ins.use { input ->
            FileOutputStream(dest).use { output ->
                val buf = ByteArray(16 * 1024)
                var n: Int
                while (input.read(buf).also { n = it } > 0) {
                    output.write(buf, 0, n)
                }
            }
        }
        dest
    }
}

@Composable
fun LauncherWallpaperLayer(
    bgMode: LauncherBgMode,
    mediaUri: String,
    videoAudio: Boolean,
    parallaxOffset: Float,
    dimAlpha: Float,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    var videoFailed by remember(mediaUri, bgMode) { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            bgMode == LauncherBgMode.VIDEO && mediaUri.isNotBlank() && !videoFailed -> {
                LoopingVideoWallpaper(
                    uriString = mediaUri,
                    withAudio = videoAudio,
                    onError = { videoFailed = true },
                    modifier = Modifier.fillMaxSize()
                )
            }
            bgMode == LauncherBgMode.IMAGE && mediaUri.isNotBlank() -> {
                var bmp by remember(mediaUri) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(mediaUri) {
                    bmp = withContext(Dispatchers.IO) {
                        runCatching {
                            val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                            when {
                                mediaUri.startsWith("/") -> BitmapFactory.decodeFile(mediaUri, opts)
                                mediaUri.startsWith("file://") -> Uri.parse(mediaUri).path?.let { BitmapFactory.decodeFile(it, opts) }
                                else -> ctx.contentResolver.openInputStream(Uri.parse(mediaUri))?.use {
                                    BitmapFactory.decodeStream(it, null, opts)
                                }
                            }
                        }.getOrNull()
                    }
                }
                val loaded = bmp
                if (loaded != null) {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.08f
                                scaleY = 1.08f
                                translationX = (-parallaxOffset * 34f).coerceIn(-48f, 48f)
                            }
                    )
                } else {
                    WaveWallpaperCanvas(
                        top = Color(0xFF0A2A88),
                        mid = Color(0xFF071952),
                        bot = Color(0xFF030B26),
                        waveColor = accentColor
                    )
                }
            }
            bgMode == LauncherBgMode.MATRIX -> MatrixRainCanvas(accent = accentColor)
            bgMode == LauncherBgMode.RADAR -> RadarSweepCanvas(accent = accentColor)
            bgMode == LauncherBgMode.STARSHIP -> StarshipConsoleCanvas(accent = accentColor)
            bgMode == LauncherBgMode.OLED_BLACK -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            )
            bgMode == LauncherBgMode.OBSIDIAN -> WaveWallpaperCanvas(
                top = Color(0xFF0B1020),
                mid = Color(0xFF060912),
                bot = Color(0xFF03040A),
                waveColor = accentColor
            )
            bgMode == LauncherBgMode.SUNSET -> WaveWallpaperCanvas(
                top = Color(0xFF3A160B),
                mid = Color(0xFF1F0D12),
                bot = Color(0xFF0B070A),
                waveColor = accentColor
            )
            else -> WaveWallpaperCanvas(
                top = Color(0xFF0A2A88),
                mid = Color(0xFF071952),
                bot = Color(0xFF030B26),
                waveColor = accentColor
            )
        }

        if (dimAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha.coerceIn(0f, 0.85f)))
            )
        }
    }
}

@Composable
private fun LoopingVideoWallpaper(
    uriString: String,
    withAudio: Boolean,
    onError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }

    LaunchedEffect(withAudio, mediaPlayerRef) {
        runCatching {
            val vol = if (withAudio) 1f else 0f
            mediaPlayerRef?.setVolume(vol, vol)
        }
    }

    DisposableEffect(lifecycleOwner, videoViewRef) {
        val obs = LifecycleEventObserver { _, event ->
            val vv = videoViewRef ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> runCatching { vv.start() }
                Lifecycle.Event.ON_PAUSE -> runCatching { vv.pause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            runCatching { videoViewRef?.stopPlayback() }
            mediaPlayerRef = null
        }
    }

    val parsedUri = remember(uriString) {
        when {
            uriString.startsWith("/") -> Uri.fromFile(File(uriString))
            else -> Uri.parse(uriString)
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            VideoView(context).apply {
                videoViewRef = this
                setOnPreparedListener { mp ->
                    mediaPlayerRef = mp
                    mp.isLooping = true
                    val vol = if (withAudio) 1f else 0f
                    mp.setVolume(vol, vol)
                    mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                    start()
                }
                setOnErrorListener { _, _, _ ->
                    onError()
                    true
                }
                runCatching { setVideoURI(parsedUri) }.onFailure { onError() }
            }
        },
        update = { vv ->
            val curTag = vv.tag as? String
            if (curTag != uriString) {
                vv.tag = uriString
                runCatching {
                    vv.setVideoURI(parsedUri)
                }.onFailure { onError() }
            }
            runCatching {
                val vol = if (withAudio) 1f else 0f
                mediaPlayerRef?.setVolume(vol, vol)
            }
        }
    )
}

@Composable
private fun WaveWallpaperCanvas(top: Color, mid: Color, bot: Color, waveColor: Color) {
    val infinite = rememberInfiniteTransition(label = "psWave")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Restart),
        label = "psWavePhase"
    )
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(brush = Brush.verticalGradient(listOf(top, mid, bot)))
        val w = size.width
        val h = size.height
        for (i in 0 until 4) {
            val path = Path()
            val baseY = h * (0.32f + i * 0.14f)
            val amp = h * (0.042f + i * 0.012f)
            val offset = phase + i * 0.85f
            path.moveTo(0f, baseY)
            var x = 0f
            val step = (w / 46f).coerceAtLeast(16f)
            while (x <= w + step) {
                val y = baseY + sin((x / w) * 2.2 * PI + offset).toFloat() * amp
                path.lineTo(x, y)
                x += step
            }
            drawPath(
                path = path,
                color = waveColor.copy(alpha = (0.11f - i * 0.018f).coerceAtLeast(0.02f)),
                style = Stroke(width = (3.4f - i * 0.5f).coerceAtLeast(1.2f))
            )
            path.lineTo(w, h)
            path.lineTo(0f, h)
            path.close()
            drawPath(
                path = path,
                brush = Brush.verticalGradient(
                    colors = listOf(waveColor.copy(alpha = (0.09f - i * 0.014f).coerceAtLeast(0.015f)), Color.Transparent),
                    startY = baseY - amp,
                    endY = h
                )
            )
        }
    }
}

@Composable
private fun MatrixRainCanvas(accent: Color) {
    val infinite = rememberInfiniteTransition(label = "matrixRain")
    val tick by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "matrixTick"
    )
    val drops = remember {
        val rng = Random(42)
        List(36) { Triple(rng.nextFloat(), rng.nextFloat(), 0.55f + rng.nextFloat() * 0.9f) }
    }
    val matrixGreen = if (accent == Color(0xFF38BDF8)) Color(0xFF10B981) else accent
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF010805), Color(0xFF02110A), Color(0xFF000402))))
        val w = size.width
        val h = size.height
        drops.forEachIndexed { idx, (xFrac, startOffset, speed) ->
            val x = xFrac * w
            val headY = (((tick * speed) + startOffset) % 1.25f - 0.15f) * h
            val segCount = 12
            for (s in 0 until segCount) {
                val y = headY - s * 18f
                if (y < -20f || y > h + 20f) continue
                val alpha = ((1f - s.toFloat() / segCount) * 0.58f).coerceIn(0f, 0.7f)
                drawRect(
                    color = if (s == 0) Color(0xFFD1FAE5).copy(alpha = 0.85f) else matrixGreen.copy(alpha = alpha),
                    topLeft = Offset(x, y),
                    size = androidx.compose.ui.geometry.Size(width = if (idx % 3 == 0) 6f else 4f, height = 12f)
                )
            }
        }
    }
}

@Composable
private fun RadarSweepCanvas(accent: Color) {
    val infinite = rememberInfiniteTransition(label = "radarSweep")
    val angle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Restart),
        label = "radarAngle"
    )
    val blips = remember {
        listOf(0.28f to 0.7f, 0.55f to 2.1f, 0.74f to 3.9f, 0.42f to 5.0f, 0.82f to 1.2f)
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(Brush.radialGradient(listOf(Color(0xFF051C2C), Color(0xFF020B14), Color(0xFF01050A))))
        val cx = size.width * 0.5f
        val cy = size.height * 0.46f
        val maxR = minOf(size.width, size.height) * 0.44f
        for (i in 1..4) {
            drawCircle(
                color = accent.copy(alpha = 0.16f),
                radius = maxR * (i / 4f),
                center = Offset(cx, cy),
                style = Stroke(width = 1.6f)
            )
        }
        drawLine(accent.copy(alpha = 0.13f), Offset(cx - maxR, cy), Offset(cx + maxR, cy), strokeWidth = 1.2f)
        drawLine(accent.copy(alpha = 0.13f), Offset(cx, cy - maxR), Offset(cx, cy + maxR), strokeWidth = 1.2f)

        val sweepRad = Math.toRadians(angle.toDouble())
        val ex = cx + (cos(sweepRad) * maxR).toFloat()
        val ey = cy + (sin(sweepRad) * maxR).toFloat()
        drawArc(
            brush = Brush.sweepGradient(
                0f to Color.Transparent,
                0.78f to Color.Transparent,
                0.98f to accent.copy(alpha = 0.28f),
                1f to Color.Transparent,
                center = Offset(cx, cy)
            ),
            startAngle = angle - 55f,
            sweepAngle = 55f,
            useCenter = true,
            topLeft = Offset(cx - maxR, cy - maxR),
            size = androidx.compose.ui.geometry.Size(maxR * 2f, maxR * 2f)
        )
        drawLine(accent.copy(alpha = 0.72f), Offset(cx, cy), Offset(ex, ey), strokeWidth = 2.4f)

        blips.forEach { (rFrac, theta) ->
            val bx = cx + (cos(theta.toDouble()) * maxR * rFrac).toFloat()
            val by = cy + (sin(theta.toDouble()) * maxR * rFrac).toFloat()
            val diff = ((angle - Math.toDegrees(theta.toDouble()).toFloat()) + 360f) % 360f
            val alpha = (1f - (diff / 180f)).coerceIn(0.12f, 0.95f)
            drawCircle(accent.copy(alpha = alpha), radius = 5.5f, center = Offset(bx, by))
            drawCircle(accent.copy(alpha = alpha * 0.35f), radius = 14f, center = Offset(bx, by), style = Stroke(1.5f))
        }
    }
}

@Composable
private fun StarshipConsoleCanvas(accent: Color) {
    val infinite = rememberInfiniteTransition(label = "starship")
    val progress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart),
        label = "starshipP"
    )
    val stars = remember {
        val rng = Random(99)
        List(90) {
            Triple(
                rng.nextFloat() * 2f - 1f,
                rng.nextFloat() * 2f - 1f,
                rng.nextFloat()
            )
        }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF060314), Color(0xFF0D0826), Color(0xFF03020A))))
        val cx = size.width * 0.5f
        val cy = size.height * 0.42f
        val horizonY = size.height * 0.72f

        // Subtle futuristic horizon grid
        for (i in 0..8) {
            val t = i / 8f
            val y = horizonY + (size.height - horizonY) * (t * t)
            drawLine(accent.copy(alpha = 0.08f + t * 0.08f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        for (j in -6..6) {
            val bx = cx + j * (size.width * 0.16f)
            drawLine(accent.copy(alpha = 0.09f), Offset(cx + j * 14f, horizonY), Offset(bx, size.height), strokeWidth = 1f)
        }

        // Moving stars
        stars.forEach { (sx, sy, depthOffset) ->
            val z = ((1f - progress + depthOffset) % 1f).coerceAtLeast(0.05f)
            val px = cx + (sx / z) * (size.width * 0.35f)
            val py = cy + (sy / z) * (size.height * 0.35f)
            if (px in 0f..size.width && py in 0f..size.height) {
                val r = ((1f - z) * 3.8f).coerceAtLeast(0.8f)
                val alpha = (1f - z).coerceIn(0.15f, 0.95f)
                drawCircle(
                    color = if (r > 2.6f) accent.copy(alpha = alpha) else Color.White.copy(alpha = alpha),
                    radius = r,
                    center = Offset(px, py)
                )
            }
        }
    }
}
