package me.champdev.weblock

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat

/**
 * Modo Gamer: consola de videojuegos y lanzador opcional estilo PS4/PS5/Beacon.
 * - Funciona en horizontal (consola / TV) y vertical (handheld / móvil).
 * - Soporta táctil, control remoto Android TV y mando Bluetooth/USB (L1/R1, X, Y, START, B).
 * - Es completamente opcional elegirlo como launcher por defecto.
 */
class GamerModeActivity : ComponentActivity() {

    private val isDefaultHomeState = mutableStateOf(false)
    private val showHomePromptState = mutableStateOf(false)
    private val refreshTick = mutableIntStateOf(0)

    // External key signals relayed cleanly into Compose
    private val externalTabCycle = mutableIntStateOf(0)
    private val externalOpenSearch = mutableIntStateOf(0)
    private val externalOpenOptions = mutableIntStateOf(0)
    private val externalOpenSettings = mutableIntStateOf(0)

    private val homeRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val nowDefault = GamerModeRepository.isDefaultLauncher(this)
        isDefaultHomeState.value = nowDefault
        showHomePromptState.value = false
        if (nowDefault) {
            Toast.makeText(this, "✓ Modo Gamer configurado como launcher", Toast.LENGTH_SHORT).show()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(App.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView)?.apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val isDefault = GamerModeRepository.isDefaultLauncher(this)
        isDefaultHomeState.value = isDefault
        showHomePromptState.value = !isDefault && GamerModeRepository.shouldPromptDefaultLauncher(this)

        setContent {
            NexusTheme {
                BackHandler {
                    exitToNexusOs()
                }
                GamerModeLauncherScreen(
                    isDefaultHome = isDefaultHomeState.value,
                    showDefaultHomePrompt = showHomePromptState.value,
                    refreshTick = refreshTick.intValue,
                    tabCycleSignal = externalTabCycle.intValue,
                    openSearchSignal = externalOpenSearch.intValue,
                    openOptionsSignal = externalOpenOptions.intValue,
                    openSettingsSignal = externalOpenSettings.intValue,
                    onRequestSetDefaultLauncher = { requestDefaultLauncher() },
                    onDismissHomePrompt = { neverAsk ->
                        if (neverAsk) GamerModeRepository.setNeverAskDefaultLauncher(this, true)
                        showHomePromptState.value = false
                    },
                    onOpenNexusTile = { kind -> openNexusTile(kind) },
                    onWebSearch = { query ->
                        val url = "https://www.google.com/search?q=" + Uri.encode(query)
                        startActivity(
                            WebActivity.open(this, query, url, url)
                                .putExtra("showUrlBar", true)
                                .putExtra("searchEngine", "google")
                        )
                    },
                    onExitGamerMode = { exitToNexusOs() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isDefaultHomeState.value = GamerModeRepository.isDefaultLauncher(this)
        refreshTick.intValue += 1
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                externalTabCycle.intValue -= 1
                return true
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                externalTabCycle.intValue += 1
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_SEARCH -> {
                externalOpenSearch.intValue += 1
                return true
            }
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_MENU -> {
                externalOpenOptions.intValue += 1
                return true
            }
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT -> {
                externalOpenSettings.intValue += 1
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun requestDefaultLauncher() {
        try {
            homeRoleLauncher.launch(GamerModeRepository.buildDefaultLauncherIntent(this))
        } catch (_: Throwable) {
            Toast.makeText(
                this,
                "Abre Ajustes → Aplicaciones → Inicio para elegir Nexus Gamer.",
                Toast.LENGTH_LONG
            ).show()
            showHomePromptState.value = false
        }
    }

    private fun openNexusTile(kind: String) {
        val intent = when (kind) {
            "youtube" -> Intent(this, YouTubeActivity::class.java)
            "iptv" -> Intent(this, IptvActivity::class.java)
            "doramas" -> Intent(this, DoramasActivity::class.java)
            "downloads" -> Intent(this, DownloadsActivity::class.java)
            "player" -> Intent(this, NexusPlayerActivity::class.java)
            else -> Intent(this, Home::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        AnimUtil.startWithTransition(this, intent)
    }

    private fun exitToNexusOs() {
        if (isTaskRoot) {
            startActivity(Intent(this, Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        AnimUtil.finishWithTransition(this)
    }
}
