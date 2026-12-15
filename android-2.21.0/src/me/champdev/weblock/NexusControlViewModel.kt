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
    val isKidProfile: Boolean = false,
    val extractors: List<ExternalExtractors.ExtractorDef> = emptyList(),
    val repos: List<ExternalExtractors.RepoSource> = emptyList(),
    val selectedCategory: String = ExternalExtractors.CAT_ALL,
    val isSyncingRepo: Boolean = false,
    val testResultText: String = "",
    val snackMessage: String? = null,
    val vipState: VipStatusState = VipStatusState.Unconfigured,
    val vipEndpoint: String = AppwriteVipManager.DEFAULT_ENDPOINT,
    val vipProjectId: String = "",
    val vipBusy: Boolean = false,
    val vipMessage: String = "",
    val pendingCheckout: VipCheckoutResult? = null,
    val adminBusy: Boolean = false,
    val adminMessage: String = "",
    val adminTarget: AdminVipTarget? = null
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
            val vipCfg = AppwriteVipManager.getConfig(ctx)
            val vipResult = AppwriteVipManager.readVipStatus(ctx)
            _uiState.update {
                it.copy(
                    warpEnabled = Warp.isEnabled(),
                    warpStatus = warpStateLabel(),
                    warpPort = Warp.port,
                    netMode = NetSpeedGuard.mode(),
                    netSummary = NetSpeedGuard.statusSummary(),
                    netReason = NetSpeedGuard.lastReason(),
                    isSlowNetActive = NetSpeedGuard.isUltraSlow(),
                    audioBoostUnlocked = true,
                    primaryAbi = OnDemandModules.primaryAbi(),
                    modules = catalog,
                    installedDiskText = OnDemandModules.formatBytes(totalBytes),
                    isKidProfile = Profiles.isKidActive(),
                    extractors = exts,
                    repos = repoList,
                    vipEndpoint = vipCfg.endpoint,
                    vipProjectId = if (vipCfg.projectId == AppwriteVipManager.DEFAULT_PROJECT_ID) "" else vipCfg.projectId,
                    vipState = vipResult.getOrElse { current ->
                        if (vipCfg.isConfigured) it.vipState else VipStatusState.Unconfigured
                    },
                    pendingCheckout = if ((vipResult.getOrNull() as? VipStatusState.Loaded)?.account?.esVip == true) {
                        null
                    } else {
                        it.pendingCheckout
                    }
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

    fun saveVipServerConfig(endpoint: String, projectId: String) {
        val ctx = getApplication<Application>()
        if (projectId.trim().isEmpty()) {
            _uiState.update { it.copy(vipMessage = "Ingresa un Project ID válido de Appwrite.") }
            return
        }
        AppwriteVipManager.saveServerConfig(ctx, endpoint, projectId)
        _uiState.update {
            it.copy(
                vipEndpoint = endpoint.trim().ifEmpty { AppwriteVipManager.DEFAULT_ENDPOINT },
                vipProjectId = projectId.trim(),
                vipMessage = "Servidor Appwrite guardado. Ahora inicia sesión o crea tu cuenta."
            )
        }
        refreshVipStatus(showFeedback = true)
    }

    fun refreshVipStatus(showFeedback: Boolean = false) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = AppwriteVipManager.readVipStatus(ctx)
            res.fold(
                onSuccess = { state ->
                    val feedback = when {
                        !showFeedback -> ""
                        state is VipStatusState.Loaded && state.account.esVip ->
                            "✓ Membresía VIP verificada y activa."
                        state is VipStatusState.Loaded ->
                            "Estado actualizado: esVIP = false (aún pendiente de activación)."
                        state is VipStatusState.SignedOut ->
                            "Servidor conectado. Inicia sesión para ver tu estado VIP."
                        else -> "Configura primero tu Project ID de Appwrite."
                    }
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipState = state,
                            vipMessage = feedback.ifEmpty { it.vipMessage },
                            pendingCheckout = if ((state as? VipStatusState.Loaded)?.account?.esVip == true) {
                                null
                            } else {
                                it.pendingCheckout
                            }
                        )
                    }
                    if (showFeedback && feedback.isNotEmpty()) postMessage(feedback)
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo consultar el estado VIP."
                    _uiState.update { it.copy(vipBusy = false, vipMessage = msg) }
                    if (showFeedback) postMessage(msg)
                }
            )
        }
    }

    fun signInVip(email: String, password: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true, vipMessage = "Iniciando sesión en Appwrite…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = AppwriteVipManager.signIn(ctx, email, password)
            res.fold(
                onSuccess = { state ->
                    val okMsg = if ((state as? VipStatusState.Loaded)?.account?.esVip == true) {
                        "✓ Sesión iniciada · Cuenta VIP activa"
                    } else {
                        "✓ Sesión iniciada · Listo para adquirir VIP"
                    }
                    _uiState.update { it.copy(vipBusy = false, vipState = state, vipMessage = okMsg) }
                    postMessage(okMsg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "Error al iniciar sesión."
                    _uiState.update { it.copy(vipBusy = false, vipMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun signUpVip(name: String, email: String, password: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true, vipMessage = "Creando cuenta en Appwrite…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = AppwriteVipManager.signUp(ctx, name, email, password)
            res.fold(
                onSuccess = { state ->
                    val msg = "✓ Cuenta creada y sesión iniciada."
                    _uiState.update { it.copy(vipBusy = false, vipState = state, vipMessage = msg) }
                    postMessage(msg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "Error al registrar cuenta."
                    _uiState.update { it.copy(vipBusy = false, vipMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun signOutVip() {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val state = AppwriteVipManager.signOut(ctx).getOrDefault(VipStatusState.SignedOut)
            _uiState.update {
                it.copy(
                    vipBusy = false,
                    vipState = state,
                    pendingCheckout = null,
                    adminTarget = null,
                    adminMessage = "",
                    vipMessage = "Sesión cerrada en este dispositivo."
                )
            }
            postMessage("Sesión Appwrite cerrada")
        }
    }

    fun adminLookupVip(targetId: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.adminBusy) return
        _uiState.update { it.copy(adminBusy = true, adminMessage = "Buscando usuario en Appwrite…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = AppwriteVipManager.adminManageVip(ctx, "lookup", targetId, 0)
            res.fold(
                onSuccess = { target ->
                    _uiState.update {
                        it.copy(
                            adminBusy = false,
                            adminTarget = target,
                            adminMessage = "Cuenta encontrada: ${target.email.ifBlank { target.userId }}"
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se encontró el usuario."
                    _uiState.update { it.copy(adminBusy = false, adminTarget = null, adminMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun adminGrantVip(targetId: String, durationDays: Int) {
        val ctx = getApplication<Application>()
        if (_uiState.value.adminBusy) return
        _uiState.update { it.copy(adminBusy = true, adminMessage = "Activando Nexus VIP gratis (Nivel Dios ∞)…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = AppwriteVipManager.adminManageVip(ctx, "grant", targetId, durationDays)
            res.fold(
                onSuccess = { target ->
                    val msg = target.message.ifBlank { "✓ Nexus VIP activado sin costo para ${target.userId}" }
                    _uiState.update {
                        it.copy(adminBusy = false, adminTarget = target, adminMessage = msg)
                    }
                    postMessage(msg)
                    refreshVipStatus(showFeedback = false)
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo otorgar VIP."
                    _uiState.update { it.copy(adminBusy = false, adminMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun adminRevokeVip(targetId: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.adminBusy) return
        _uiState.update { it.copy(adminBusy = true, adminMessage = "Revocando membresía VIP…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = AppwriteVipManager.adminManageVip(ctx, "revoke", targetId, 0)
            res.fold(
                onSuccess = { target ->
                    val msg = target.message.ifBlank { "VIP revocado para ${target.userId}" }
                    _uiState.update {
                        it.copy(adminBusy = false, adminTarget = target, adminMessage = msg)
                    }
                    postMessage(msg)
                    refreshVipStatus(showFeedback = false)
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo revocar VIP."
                    _uiState.update { it.copy(adminBusy = false, adminMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun startVipCheckout(onOpenBrowser: (String) -> Unit) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update {
            it.copy(vipBusy = true, vipMessage = "Generando factura USDT BEP-20 en PayerURL…")
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = AppwriteVipManager.createVipCheckout(ctx)
            res.fold(
                onSuccess = { checkout ->
                    if (checkout.alreadyVip) {
                        val refreshed = AppwriteVipManager.readVipStatus(ctx).getOrNull()
                        _uiState.update {
                            it.copy(
                                vipBusy = false,
                                vipState = refreshed ?: it.vipState,
                                pendingCheckout = null,
                                vipMessage = checkout.message
                            )
                        }
                        postMessage(checkout.message)
                    } else {
                        _uiState.update {
                            it.copy(
                                vipBusy = false,
                                pendingCheckout = checkout,
                                vipMessage = "Orden ${checkout.orderId} lista (${checkout.amount} ${checkout.currency} ${checkout.network}). Abriendo navegador…"
                            )
                        }
                        launch(Dispatchers.Main) {
                            onOpenBrowser(checkout.redirectUrl)
                        }
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo generar el enlace de pago."
                    _uiState.update { it.copy(vipBusy = false, vipMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun consumeSnack() {
        _uiState.update { it.copy(snackMessage = null) }
    }

    private fun postMessage(msg: String) {
        _uiState.update { it.copy(snackMessage = msg) }
    }
}

