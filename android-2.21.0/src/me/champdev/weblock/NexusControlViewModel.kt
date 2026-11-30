package me.champdev.weblock

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NexusControlUiState(
    val warpEnabled: Boolean = true,
    val warpStatus: String = "INACTIVO",
    val warpPort: Int = 0,
    val netMode: String = NetSpeedGuard.MODE_AUTO,
    val netSummary: String = "",
    val netReason: String = "",
    val isSlowNetActive: Boolean = false,
    val audioBoostUnlocked: Boolean = true,
    val primaryAbi: String = "arm64-v8a",
    val modules: List<OnDemandModules.ModuleInfo> = emptyList(),
    val installedDiskText: String = "0 B",
    val activeModuleId: String? = null,
    val moduleProgress: Int = 0,
    val moduleProgressText: String = "",
    val ytdlpVersion: String = "Bajo demanda",
    val isKidProfile: Boolean = false,
    val extractors: List<ExternalExtractors.ExtractorDef> = emptyList(),
    val repos: List<ExternalExtractors.RepoSource> = emptyList(),
    val selectedCategory: String = ExternalExtractors.CAT_ALL,
    val isSyncingRepo: Boolean = false,
    val testResultText: String = "",
    val snackMessage: String? = null
)

class NexusControlViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(NexusControlUiState())
    val uiState: StateFlow<NexusControlUiState> = _uiState.asStateFlow()

    private val warpListener = Runnable { refreshTelemetry() }
    private val netListener = Runnable { refreshTelemetry() }

    init {
        Warp.listeners.add(warpListener)
        NetSpeedGuard.addListener(netListener)
        refreshAll()
    }

    override fun onCleared() {
        Warp.listeners.remove(warpListener)
        NetSpeedGuard.removeListener(netListener)
        super.onCleared()
    }

    fun refreshAll() {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val catalog = OnDemandModules.catalog(ctx)
            val totalBytes = OnDemandModules.totalInstalledBytes(ctx)
            val exts = ExternalExtractors.byCategory(_uiState.value.selectedCategory)
            val repoList = ExternalExtractors.syncedRepositories()
            _uiState.update {
                it.copy(
                    warpEnabled = Warp.isEnabled(),
                    warpStatus = warpStateLabel(),
                    warpPort = Warp.port,
                    netMode = NetSpeedGuard.mode(),
                    netSummary = NetSpeedGuard.statusSummary(),
                    netReason = NetSpeedGuard.lastReason(),
                    isSlowNetActive = NetSpeedGuard.isUltraSlow(),
                    audioBoostUnlocked = LevelsRewards.isVolume300Unlocked(),
                    primaryAbi = OnDemandModules.primaryAbi(),
                    modules = catalog,
                    installedDiskText = OnDemandModules.formatBytes(totalBytes),
                    ytdlpVersion = YtDlpEngine.cachedVersion(),
                    isKidProfile = Profiles.isKidActive(),
                    extractors = exts,
                    repos = repoList
                )
            }
        }
    }

    private fun refreshTelemetry() {
        _uiState.update {
            it.copy(
                warpEnabled = Warp.isEnabled(),
                warpStatus = warpStateLabel(),
                warpPort = Warp.port,
                netMode = NetSpeedGuard.mode(),
                netSummary = NetSpeedGuard.statusSummary(),
                netReason = NetSpeedGuard.lastReason(),
                isSlowNetActive = NetSpeedGuard.isUltraSlow(),
                isKidProfile = Profiles.isKidActive()
            )
        }
    }

    private fun warpStateLabel(): String = when (Warp.state) {
        Warp.State.ON -> "CONECTADO"
        Warp.State.CONNECTING -> "CONECTANDO…"
        Warp.State.FAILED -> "REINTENTANDO"
        else -> if (Warp.isEnabled()) "EN ESPERA" else "APAGADO"
    }

    fun toggleWarp() {
        val next = !Warp.isEnabled()
        Warp.setEnabled(next)
        if (!next) {
            Warp.route(false)
        } else {
            Warp.route(true)
        }
        refreshTelemetry()
        postMessage(if (next) "WARP activado manualmente" else "WARP desactivado manualmente")
    }

    fun setSlowMode(mode: String) {
        NetSpeedGuard.setMode(mode)
        refreshTelemetry()
        val label = when (mode) {
            NetSpeedGuard.MODE_ON -> "Modo 50KB forzado ON"
            NetSpeedGuard.MODE_OFF -> "Modo 50KB desactivado manual"
            else -> "Monitor continuo AUTO activado"
        }
        postMessage(label)
    }

    fun installModule(id: String) {
        if (_uiState.value.activeModuleId != null) return
        val ctx = getApplication<Application>()
        _uiState.update {
            it.copy(activeModuleId = id, moduleProgress = 2, moduleProgressText = "Iniciando descarga modular…")
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = OnDemandModules.installModule(ctx, id) { pct, msg ->
                _uiState.update { s -> s.copy(moduleProgress = pct, moduleProgressText = msg) }
            }
            if (res.success) YtDlpEngine.init(ctx)
            _uiState.update { it.copy(activeModuleId = null, moduleProgress = 0, moduleProgressText = "") }
            refreshAll()
            postMessage(res.message)
        }
    }

    fun installAllModules() {
        if (_uiState.value.activeModuleId != null) return
        val ctx = getApplication<Application>()
        _uiState.update {
            it.copy(activeModuleId = "stack", moduleProgress = 2, moduleProgressText = "Preparando módulos bajo demanda…")
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = OnDemandModules.installStack(ctx, true) { pct, msg ->
                _uiState.update { s -> s.copy(moduleProgress = pct, moduleProgressText = msg) }
            }
            _uiState.update { it.copy(activeModuleId = null, moduleProgress = 0, moduleProgressText = "") }
            refreshAll()
            postMessage(res.message)
        }
    }

    fun checkYtDlpUpdate() {
        if (_uiState.value.activeModuleId != null) return
        val ctx = getApplication<Application>()
        _uiState.update {
            it.copy(activeModuleId = OnDemandModules.MOD_YTDLP, moduleProgress = 25, moduleProgressText = "Buscando actualización oficial yt-dlp…")
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = YtDlpEngine.autoUpdateIfDue(ctx, true)
            _uiState.update { it.copy(activeModuleId = null, moduleProgress = 0, moduleProgressText = "") }
            refreshAll()
            postMessage(res.statusText)
        }
    }

    fun uninstallModule(id: String) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            OnDemandModules.uninstallModule(ctx, id)
            refreshAll()
            postMessage("Módulo $id eliminado del almacenamiento (espacio liberado)")
        }
    }

    fun selectExtractorCategory(category: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val filtered = ExternalExtractors.byCategory(category)
            _uiState.update { it.copy(selectedCategory = category, extractors = filtered) }
        }
    }

    fun toggleExtractor(id: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            ExternalExtractors.setExtractorEnabled(id, enabled)
            refreshAll()
        }
    }

    fun syncRepoUrl(rawUrl: String) {
        if (_uiState.value.isSyncingRepo) return
        _uiState.update { it.copy(isSyncingRepo = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = ExternalExtractors.syncRepository(rawUrl)
            _uiState.update { it.copy(isSyncingRepo = false) }
            refreshAll()
            postMessage(res.message)
        }
    }

    fun resetExtractors() {
        viewModelScope.launch(Dispatchers.IO) {
            ExternalExtractors.resetToBuiltInDefaults()
            refreshAll()
            postMessage("Extractores restaurados al catálogo base")
        }
    }

    fun testExtractorUrl(rawUrl: String) {
        val url = NexusLinkDownloader.extractFirstUrl(rawUrl)
        if (url.isEmpty()) {
            _uiState.update { it.copy(testResultText = "Ingresa una URL válida para probar el extractor.") }
            return
        }
        _uiState.update { it.copy(testResultText = "Analizando $url…") }
        viewModelScope.launch(Dispatchers.IO) {
            val extRes = ExternalExtractors.extractMedia(url, null)
            val msg = when {
                extRes.blockedByKidMode -> "🚫 ${extRes.error}"
                extRes.matched && extRes.mediaUrls.isNotEmpty() ->
                    "✓ ${extRes.extractorName}: ${extRes.mediaUrls.size} streams encontrados\n• ${extRes.mediaUrls.first()}"
                extRes.matched ->
                    "⚠ Coincidió con ${extRes.extractorName}, pero no devolvió streams directos (${extRes.error})"
                else -> {
                    val dl = NexusLinkDownloader.analyzeUrl(url)
                    if (dl.streams.isNotEmpty()) {
                        "✓ ${dl.extractor}: ${dl.streams.size} opciones (${dl.streams.first().label})"
                    } else {
                        "Sin coincidencia de extractor (${dl.error})"
                    }
                }
            }
            _uiState.update { it.copy(testResultText = msg) }
        }
    }

    fun consumeSnack() {
        _uiState.update { it.copy(snackMessage = null) }
    }

    private fun postMessage(msg: String) {
        _uiState.update { it.copy(snackMessage = msg) }
    }
}
