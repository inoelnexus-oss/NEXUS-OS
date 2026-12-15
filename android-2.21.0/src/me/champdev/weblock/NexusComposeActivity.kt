package me.champdev.weblock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.serialization.Serializable

@Serializable
data object RouteOverview

@Serializable
data object RouteModules

@Serializable
data object RouteExtractors

@Serializable
data object RouteVip

@Serializable
data object RouteGuide

private data class NavTab(
    val route: Any,
    val label: String,
    val icon: ImageVector,
    val tag: String
)

class NexusComposeActivity : ComponentActivity() {

    private val viewModel: NexusControlViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialTab = intent?.getStringExtra(EXTRA_START_TAB) ?: TAB_OVERVIEW

        setContent {
            NexusTheme {
                NexusComposeShell(
                    viewModel = viewModel,
                    initialTab = initialTab,
                    onBack = { finish() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAll()
    }

    companion object {
        const val EXTRA_START_TAB = "start_tab"
        const val TAB_OVERVIEW = "overview"
        const val TAB_MODULES = "modules"
        const val TAB_EXTRACTORS = "extractors"
        const val TAB_VIP = "vip"
        const val TAB_GUIDE = "guide"

        @JvmStatic
        fun open(context: Context, startTab: String = TAB_OVERVIEW): Intent {
            return Intent(context, NexusComposeActivity::class.java)
                .putExtra(EXTRA_START_TAB, startTab)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
private fun NexusComposeShell(
    viewModel: NexusControlViewModel,
    initialTab: String,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val navController = rememberNavController()
    val windowSize = calculateWindowSizeClass(androidx.compose.ui.platform.LocalContext.current as ComponentActivity)
    val useRail = windowSize.widthSizeClass != WindowWidthSizeClass.Compact || App.tv

    val startDest: Any = remember(initialTab) {
        when (initialTab) {
            NexusComposeActivity.TAB_MODULES -> RouteModules
            NexusComposeActivity.TAB_EXTRACTORS -> RouteExtractors
            NexusComposeActivity.TAB_VIP -> RouteVip
            NexusComposeActivity.TAB_GUIDE -> RouteGuide
            else -> RouteOverview
        }
    }

    val tabs = remember {
        listOf(
            NavTab(RouteOverview, "Centro", Icons.Filled.Dashboard, "nav_overview"),
            NavTab(RouteModules, "Módulos", Icons.Filled.CloudDownload, "nav_modules"),
            NavTab(RouteExtractors, "Extractores", Icons.Filled.Extension, "nav_extractors"),
            NavTab(RouteVip, "VIP", Icons.Filled.WorkspacePremium, "nav_vip"),
            NavTab(RouteGuide, "Guía", Icons.Filled.MenuBook, "nav_guide")
        )
    }

    LaunchedEffect(state.snackMessage) {
        val msg = state.snackMessage
        if (!msg.isNullOrEmpty()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnack()
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "NEXUS OS · Material 3",
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("compose_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Volver a Inicio"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.primary
                )
            )
        },
        bottomBar = {
            if (!useRail) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEach { tab ->
                        val selected = currentDest?.hasRoute(tab.route::class) == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            modifier = Modifier.testTag(tab.tag)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (useRail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEach { tab ->
                        val selected = currentDest?.hasRoute(tab.route::class) == true
                        NavigationRailItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            modifier = Modifier.testTag(tab.tag)
                        )
                    }
                }
            }

            NavHost(
                navController = navController,
                startDestination = startDest,
                modifier = Modifier.weight(1f)
            ) {
                composable<RouteOverview> {
                    NexusDashboardScreen(
                        state = state,
                        onToggleWarp = viewModel::toggleWarp,
                        onSelectSlowMode = viewModel::setSlowMode,
                        onOpenModules = {
                            navController.navigate(RouteModules) { launchSingleTop = true }
                        },
                        onOpenExtractors = {
                            navController.navigate(RouteExtractors) { launchSingleTop = true }
                        },
                        onOpenVip = {
                            navController.navigate(RouteVip) { launchSingleTop = true }
                        }
                    )
                }
                composable<RouteModules> {
                    ModuleManagerScreen(
                        state = state,
                        onInstallModule = viewModel::installModule,
                        onInstallAll = viewModel::installAllModules,
                        onUninstallModule = viewModel::uninstallModule
                    )
                }
                composable<RouteExtractors> {
                    ExternalExtractorsScreen(
                        state = state,
                        onSelectCategory = viewModel::selectExtractorCategory,
                        onToggleExtractor = viewModel::toggleExtractor,
                        onSyncRepo = viewModel::syncRepoUrl,
                        onTestUrl = viewModel::testExtractorUrl,
                        onResetDefaults = viewModel::resetExtractors
                    )
                }
                composable<RouteVip> {
                    VipMembershipScreen(
                        state = state,
                        onSaveServerConfig = viewModel::saveVipServerConfig,
                        onRefreshStatus = { viewModel.refreshVipStatus(showFeedback = true) },
                        onSignIn = viewModel::signInVip,
                        onSignUp = viewModel::signUpVip,
                        onSignOut = viewModel::signOutVip,
                        onBuyVip = viewModel::startVipCheckout,
                        onAdminLookup = viewModel::adminLookupVip,
                        onAdminGrant = viewModel::adminGrantVip,
                        onAdminRevoke = viewModel::adminRevokeVip
                    )
                }
                composable<RouteGuide> {
                    NexusGuideScreen()
                }
            }
        }
    }
}
