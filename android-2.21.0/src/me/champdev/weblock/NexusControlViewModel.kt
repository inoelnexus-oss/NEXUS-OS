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
    val nhostAuthUrl: String = NhostVipManager.DEFAULT_AUTH_URL,
    val nhostGraphqlUrl: String = NhostVipManager.DEFAULT_GRAPHQL_URL,
    val nhostFunctionsUrl: String = NhostVipManager.DEFAULT_FUNCTIONS_URL,
    val vipBusy: Boolean = false,
    val vipMessage: String = "",
    val adminBusy: Boolean = false,
    val adminMessage: String = "",
    val adminTarget: AdminVipTarget? = null,
    val adminUsers: List<AdminVipTarget> = emptyList(),
    val tasteGenres: List<LocalTasteEngine.TasteLabel> = emptyList(),
    val tasteTags: List<LocalTasteEngine.TasteLabel> = emptyList(),
    val savedAccounts: List<NhostVipManager.SavedAccount> = emptyList(),
    val maxAccountsAllowed: Int = NexusVipEntitlements.FREE_MAX_ACCOUNTS
)

class NexusControlViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(NexusControlUiState())
    val uiState: StateFlow<NexusControlUiState> = _uiState.asStateFlow()

    private val warpListener = Runnable { refreshTelemetry() }
    private val netListener = Runnable { refreshTelemetry() }

    init {
        Warp.listeners.add(warpListener)
        NetSpeedGuard.addListener(netListener)
        refreshLocalModules()
        refreshAll()
    }

    override fun onCleared() {
        Warp.listeners.remove(warpListener)
        NetSpeedGuard.removeListener(netListener)
        super.onCleared()
    }

    fun refreshModules() {
        refreshLocalModules()
    }

    private fun refreshLocalModules() {
        val ctx = getApplication<Application>()
        val catalog = runCatching { OnDemandModules.catalog(ctx) }.getOrDefault(emptyList())
        val totalBytes = runCatching { OnDemandModules.totalUsedOrPartialBytes(ctx) }.getOrDefault(0L)
        val abi = runCatching { OnDemandModules.primaryAbi() }.getOrDefault("arm64-v8a")
        _uiState.update {
            it.copy(
                primaryAbi = abi,
                modules = catalog.ifEmpty { it.modules },
                installedDiskText = OnDemandModules.formatBytes(totalBytes)
            )
        }
    }

    fun refreshAll() {
        val ctx = getApplication<Application>()
        refreshLocalModules()
        viewModelScope.launch(Dispatchers.IO) {
            val catalog = runCatching { OnDemandModules.catalog(ctx) }.getOrDefault(emptyList())
            val totalBytes = runCatching { OnDemandModules.totalUsedOrPartialBytes(ctx) }.getOrDefault(0L)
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
                    audioBoostUnlocked = true,
                    primaryAbi = OnDemandModules.primaryAbi(),
                    modules = catalog.ifEmpty { it.modules },
                    installedDiskText = OnDemandModules.formatBytes(totalBytes),
                    isKidProfile = Profiles.isKidActive(),
                    extractors = exts,
                    repos = repoList
                )
            }
            val cfg = NhostVipManager.getConfig(ctx)
            val vipResult = NhostVipManager.readVipStatus(ctx)
            val loadedState = vipResult.getOrNull()
            val adminList = if ((loadedState as? VipStatusState.Loaded)?.account?.isGodMode == true) {
                NhostVipManager.adminListProfiles(ctx).getOrDefault(_uiState.value.adminUsers)
            } else {
                emptyList()
            }
            if (loadedState is VipStatusState.Loaded) {
                runCatching { LocalTasteEngine.syncFromNhost(ctx) }
            }
            val topGenres = runCatching { LocalTasteEngine.topGenreProfile(ctx, 6) }.getOrDefault(emptyList())
            val topTags = runCatching { LocalTasteEngine.topTagProfile(ctx, 6) }.getOrDefault(emptyList())
            val savedList = NhostVipManager.listSavedAccounts(ctx)
            val maxAcc = NhostVipManager.maxAccountsAllowed(ctx)
            val offlineFallback = NhostVipManager.cachedAccountForOffline(ctx)
            _uiState.update {
                it.copy(
                    nhostAuthUrl = cfg.authUrl,
                    nhostGraphqlUrl = cfg.graphqlUrl,
                    nhostFunctionsUrl = cfg.functionsUrl,
                    vipState = loadedState ?: when {
                        !cfg.isConfigured -> VipStatusState.Unconfigured
                        !NhostVipManager.hasSession(ctx) -> offlineFallback ?: VipStatusState.SignedOut
                        it.vipState is VipStatusState.Loaded -> it.vipState
                        else -> offlineFallback ?: VipStatusState.SignedOut
                    },
                    adminUsers = adminList,
                    tasteGenres = topGenres,
                    tasteTags = topTags,
                    savedAccounts = savedList,
                    maxAccountsAllowed = maxAcc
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
        if (!next) Warp.route(false) else Warp.route(true)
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
            refreshLocalModules()
            postMessage("Módulo $id y archivos parciales eliminados")
        }
    }

    fun installTranslationPack(langCode: String) {
        if (_uiState.value.activeModuleId != null) return
        val ctx = getApplication<Application>()
        _uiState.update {
            it.copy(activeModuleId = OnDemandModules.MOD_TRANSLATE, moduleProgress = 3, moduleProgressText = "Preparando paquete de traducción…")
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = OnDemandModules.installTranslationPack(ctx, langCode) { pct, msg ->
                _uiState.update { s -> s.copy(moduleProgress = pct, moduleProgressText = msg) }
            }
            _uiState.update { it.copy(activeModuleId = null, moduleProgress = 0, moduleProgressText = "") }
            refreshAll()
            postMessage(res.message)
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

    fun saveNhostServerConfig(authUrl: String, graphqlUrl: String, functionsUrl: String) {
        val ctx = getApplication<Application>()
        NhostVipManager.saveServerConfig(ctx, authUrl, graphqlUrl, functionsUrl)
        val cfg = NhostVipManager.getConfig(ctx)
        _uiState.update {
            it.copy(
                nhostAuthUrl = cfg.authUrl,
                nhostGraphqlUrl = cfg.graphqlUrl,
                nhostFunctionsUrl = cfg.functionsUrl,
                vipMessage = "Endpoints de Nexus OS guardados."
            )
        }
        refreshVipStatus(showFeedback = true)
    }

    fun refreshVipStatus(showFeedback: Boolean = false) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.readVipStatus(ctx)
            res.fold(
                onSuccess = { state ->
                    val adminRows = if ((state as? VipStatusState.Loaded)?.account?.isGodMode == true) {
                        NhostVipManager.adminListProfiles(ctx).getOrDefault(_uiState.value.adminUsers)
                    } else {
                        emptyList()
                    }
                    val feedback = when {
                        !showFeedback -> ""
                        state is VipStatusState.Loaded && (state.account.esVip || state.account.isGodMode) ->
                            "✓ Membresía Nexus VIP verificada vía GraphQL."
                        state is VipStatusState.Loaded ->
                            "Estado consultado en GraphQL: esVIP = false."
                        state is VipStatusState.SignedOut ->
                            "Servidor Nexus OS conectado. Inicia sesión para acceder a la app y ver tu esVIP."
                        else -> "Revisa los endpoints del servidor Nexus OS."
                    }
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipState = state,
                            vipMessage = feedback.ifEmpty { it.vipMessage },
                            adminUsers = adminRows,
                            savedAccounts = NhostVipManager.listSavedAccounts(ctx),
                            maxAccountsAllowed = NhostVipManager.maxAccountsAllowed(ctx)
                        )
                    }
                    if (showFeedback && feedback.isNotEmpty()) postMessage(feedback)
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo consultar el estado de tu cuenta Nexus OS."
                    _uiState.update { it.copy(vipBusy = false, vipMessage = msg) }
                    if (showFeedback) postMessage(msg)
                }
            )
        }
    }

    fun signInVip(email: String, password: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true, vipMessage = "Iniciando sesión en Nexus OS…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.signIn(ctx, email, password)
            res.fold(
                onSuccess = { state ->
                    val adminRows = if ((state as? VipStatusState.Loaded)?.account?.isGodMode == true) {
                        NhostVipManager.adminListProfiles(ctx).getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                    val okMsg = if ((state as? VipStatusState.Loaded)?.account?.esVip == true ||
                        (state as? VipStatusState.Loaded)?.account?.isGodMode == true) {
                        "✓ Sesión iniciada · Nexus VIP activo"
                    } else {
                        "✓ Sesión iniciada en Nexus OS"
                    }
                    runCatching { LocalTasteEngine.syncFromNhost(ctx) }
                    val topGenres = runCatching { LocalTasteEngine.topGenreProfile(ctx, 6) }.getOrDefault(emptyList())
                    val topTags = runCatching { LocalTasteEngine.topTagProfile(ctx, 6) }.getOrDefault(emptyList())
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipState = state,
                            vipMessage = okMsg,
                            adminUsers = adminRows,
                            tasteGenres = topGenres,
                            tasteTags = topTags,
                            savedAccounts = NhostVipManager.listSavedAccounts(ctx),
                            maxAccountsAllowed = NhostVipManager.maxAccountsAllowed(ctx)
                        )
                    }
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
        _uiState.update { it.copy(vipBusy = true, vipMessage = "Creando cuenta en Nexus OS…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.signUp(ctx, name, email, password)
            res.fold(
                onSuccess = { state ->
                    val msg = "✓ Cuenta Nexus OS creada y sesión iniciada."
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipState = state,
                            vipMessage = msg,
                            savedAccounts = NhostVipManager.listSavedAccounts(ctx),
                            maxAccountsAllowed = NhostVipManager.maxAccountsAllowed(ctx)
                        )
                    }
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

    fun updatePublicProfile(input: ProfileEditInput) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true, vipMessage = "Guardando tu perfil único en Nexus OS…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.updatePublicProfile(ctx, input)
            res.fold(
                onSuccess = { acc ->
                    val tag = if (acc.username.isNotBlank()) " (@${acc.username})" else ""
                    val okMsg = "✓ Perfil guardado$tag"
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipState = VipStatusState.Loaded(acc),
                            vipMessage = okMsg
                        )
                    }
                    postMessage(okMsg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo guardar tu perfil."
                    _uiState.update { it.copy(vipBusy = false, vipMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun updateProfilePreferences(preferredLanguage: String, avatarUrl: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true, vipMessage = "Guardando idioma y foto de perfil en Nexus OS…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.updateProfilePreferences(ctx, preferredLanguage, avatarUrl)
            res.fold(
                onSuccess = { acc ->
                    val okMsg = "✓ Preferencias guardadas (Idioma: ${acc.preferredLanguage.uppercase()})"
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipState = VipStatusState.Loaded(acc),
                            vipMessage = okMsg
                        )
                    }
                    postMessage(okMsg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudieron guardar las preferencias del perfil."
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
            val state = NhostVipManager.signOut(ctx).getOrDefault(VipStatusState.SignedOut)
            val remainingAccounts = NhostVipManager.listSavedAccounts(ctx)
            val maxAcc = NhostVipManager.maxAccountsAllowed(ctx)
            _uiState.update {
                it.copy(
                    vipBusy = false,
                    vipState = state,
                    adminTarget = null,
                    adminUsers = emptyList(),
                    adminMessage = "",
                    vipMessage = if (state is VipStatusState.Loaded) "Cambiaste a ${state.account.email}" else "Sesión de Nexus OS cerrada.",
                    tasteGenres = emptyList(),
                    tasteTags = emptyList(),
                    savedAccounts = remainingAccounts,
                    maxAccountsAllowed = maxAcc
                )
            }
            postMessage(if (state is VipStatusState.Loaded) "Cuenta activa: ${state.account.email}" else "Sesión cerrada")
        }
    }

    fun switchAccount(userId: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true, vipMessage = "Cambiando de cuenta…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.switchToAccount(ctx, userId)
            res.fold(
                onSuccess = { state ->
                    val adminRows = if ((state as? VipStatusState.Loaded)?.account?.isGodMode == true) {
                        NhostVipManager.adminListProfiles(ctx).getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                    runCatching { LocalTasteEngine.syncFromNhost(ctx) }
                    val topGenres = runCatching { LocalTasteEngine.topGenreProfile(ctx, 6) }.getOrDefault(emptyList())
                    val topTags = runCatching { LocalTasteEngine.topTagProfile(ctx, 6) }.getOrDefault(emptyList())
                    val label = (state as? VipStatusState.Loaded)?.account?.email.orEmpty()
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipState = state,
                            vipMessage = "✓ Cuenta activa: $label",
                            adminUsers = adminRows,
                            tasteGenres = topGenres,
                            tasteTags = topTags,
                            savedAccounts = NhostVipManager.listSavedAccounts(ctx),
                            maxAccountsAllowed = NhostVipManager.maxAccountsAllowed(ctx)
                        )
                    }
                    postMessage("Cuenta activa: $label")
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo cambiar de cuenta."
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipMessage = msg,
                            savedAccounts = NhostVipManager.listSavedAccounts(ctx),
                            maxAccountsAllowed = NhostVipManager.maxAccountsAllowed(ctx)
                        )
                    }
                    postMessage(msg)
                }
            )
        }
    }

    fun removeAccount(userId: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update { it.copy(vipBusy = true, vipMessage = "Quitando cuenta guardada…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.removeSavedAccount(ctx, userId)
            res.fold(
                onSuccess = { state ->
                    _uiState.update {
                        it.copy(
                            vipBusy = false,
                            vipState = state,
                            vipMessage = "Cuenta quitada de este dispositivo.",
                            savedAccounts = NhostVipManager.listSavedAccounts(ctx),
                            maxAccountsAllowed = NhostVipManager.maxAccountsAllowed(ctx)
                        )
                    }
                    postMessage("Cuenta quitada")
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo quitar la cuenta."
                    _uiState.update { it.copy(vipBusy = false, vipMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun verifyUsdtPayment(txHash: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.vipBusy) return
        _uiState.update {
            it.copy(vipBusy = true, vipMessage = "Verificando TxHash en BNB Smart Chain (BEP-20)…")
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.verifyPayment(ctx, txHash)
            res.fold(
                onSuccess = { outcome ->
                    if (outcome.success) {
                        val refreshed = NhostVipManager.readVipStatus(ctx).getOrNull()
                        _uiState.update {
                            it.copy(
                                vipBusy = false,
                                vipState = refreshed ?: it.vipState,
                                vipMessage = "✓ ${outcome.message} · Beneficios VIP desbloqueados"
                            )
                        }
                        postMessage("✓ Nexus VIP activado automáticamente")
                    } else {
                        _uiState.update {
                            it.copy(vipBusy = false, vipMessage = outcome.message)
                        }
                        postMessage(outcome.message)
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo verificar el pago USDT BEP-20."
                    _uiState.update { it.copy(vipBusy = false, vipMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun adminLoadProfiles() {
        val ctx = getApplication<Application>()
        if (_uiState.value.adminBusy) return
        _uiState.update { it.copy(adminBusy = true, adminMessage = "Cargando perfiles desde Nexus OS…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.adminListProfiles(ctx)
            res.fold(
                onSuccess = { rows ->
                    _uiState.update {
                        it.copy(
                            adminBusy = false,
                            adminUsers = rows,
                            adminMessage = "${rows.size} perfiles cargados"
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "Error listando perfiles."
                    _uiState.update { it.copy(adminBusy = false, adminMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun adminLookupVip(targetId: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.adminBusy) return
        _uiState.update { it.copy(adminBusy = true, adminMessage = "Buscando perfil en Nexus OS…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.adminManageVip(ctx, "lookup", targetId)
            res.fold(
                onSuccess = { target ->
                    _uiState.update {
                        it.copy(
                            adminBusy = false,
                            adminTarget = target,
                            adminMessage = "Perfil encontrado: ${target.email.ifBlank { target.userId }}"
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

    fun adminGrantVip(targetId: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.adminBusy) return
        _uiState.update { it.copy(adminBusy = true, adminMessage = "Activando Nexus VIP sin pago (Modo Dios ∞)…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.adminManageVip(ctx, "activate", targetId)
            res.fold(
                onSuccess = { target ->
                    val rows = NhostVipManager.adminListProfiles(ctx).getOrDefault(_uiState.value.adminUsers)
                    val msg = target.message.ifBlank { "✓ Nexus VIP activado sin costo" }
                    _uiState.update {
                        it.copy(adminBusy = false, adminTarget = target, adminUsers = rows, adminMessage = msg)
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
        _uiState.update { it.copy(adminBusy = true, adminMessage = "Desactivando membresía VIP…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.adminManageVip(ctx, "deactivate", targetId)
            res.fold(
                onSuccess = { target ->
                    val rows = NhostVipManager.adminListProfiles(ctx).getOrDefault(_uiState.value.adminUsers)
                    val msg = target.message.ifBlank { "VIP desactivado" }
                    _uiState.update {
                        it.copy(adminBusy = false, adminTarget = target, adminUsers = rows, adminMessage = msg)
                    }
                    postMessage(msg)
                    refreshVipStatus(showFeedback = false)
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo desactivar VIP."
                    _uiState.update { it.copy(adminBusy = false, adminMessage = msg) }
                    postMessage(msg)
                }
            )
        }
    }

    fun adminForceVip(targetId: String) {
        val ctx = getApplication<Application>()
        if (_uiState.value.adminBusy) return
        _uiState.update { it.copy(adminBusy = true, adminMessage = "Forzando estado VIP de prueba…") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = NhostVipManager.adminManageVip(ctx, "force_vip", targetId)
            res.fold(
                onSuccess = { target ->
                    val rows = NhostVipManager.adminListProfiles(ctx).getOrDefault(_uiState.value.adminUsers)
                    val msg = target.message.ifBlank { "✓ Estado VIP forzado" }
                    _uiState.update {
                        it.copy(adminBusy = false, adminTarget = target, adminUsers = rows, adminMessage = msg)
                    }
                    postMessage(msg)
                    refreshVipStatus(showFeedback = false)
                },
                onFailure = { err ->
                    val msg = err.message ?: "No se pudo forzar VIP."
                    _uiState.update { it.copy(adminBusy = false, adminMessage = msg) }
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
