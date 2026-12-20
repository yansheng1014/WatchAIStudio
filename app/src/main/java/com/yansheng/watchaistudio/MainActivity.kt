package com.yansheng.watchaistudio

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.yansheng.watchaistudio.ui.WatchAiStudioViewModel
import com.yansheng.watchaistudio.ui.screens.AboutScreen
import com.yansheng.watchaistudio.ui.screens.AccountsScreen
import com.yansheng.watchaistudio.ui.screens.FirstLaunchDisclaimerScreen
import com.yansheng.watchaistudio.ui.screens.HomeScreen
import com.yansheng.watchaistudio.ui.screens.LanImportScreen
import com.yansheng.watchaistudio.ui.screens.LegalDocScreen
import com.yansheng.watchaistudio.ui.screens.LogsScreen
import com.yansheng.watchaistudio.ui.screens.ModelsScreen
import com.yansheng.watchaistudio.ui.screens.SettingsScreen
import com.yansheng.watchaistudio.ui.theme.WatchAiStudioTheme

class MainActivity : ComponentActivity() {

    private val viewModel: WatchAiStudioViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 通知权限结果不阻断应用使用 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            WatchAiStudioTheme {
                val toast by viewModel.toastMessage.collectAsState()
                val settings by viewModel.settings.collectAsState()

                LaunchedEffect(toast) {
                    if (!toast.isNullOrBlank()) {
                        Toast.makeText(this@MainActivity, toast, Toast.LENGTH_SHORT).show()
                        viewModel.consumeToast()
                    }
                }

                AppScaffold {
                    if (!settings.disclaimerAccepted) {
                        FirstLaunchDisclaimerScreen(
                            onAccept = { viewModel.acceptDisclaimer() }
                        )
                    } else {
                        val navController = rememberSwipeDismissableNavController()
                        SwipeDismissableNavHost(
                            navController = navController,
                            startDestination = ROUTE_HOME
                        ) {
                            composable(ROUTE_HOME) {
                                HomeScreen(
                                    viewModel = viewModel,
                                    onOpenModels = { navController.navigate(ROUTE_MODELS) },
                                    onOpenAccounts = { navController.navigate(ROUTE_ACCOUNTS) },
                                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                                    onOpenLogs = { navController.navigate(ROUTE_LOGS) },
                                    onOpenAbout = { navController.navigate(ROUTE_ABOUT) }
                                )
                            }
                            composable(ROUTE_MODELS) {
                                ModelsScreen(viewModel = viewModel)
                            }
                            composable(ROUTE_ACCOUNTS) {
                                AccountsScreen(
                                    viewModel = viewModel,
                                    onOpenLanImport = { navController.navigate(ROUTE_LAN_IMPORT) }
                                )
                            }
                            composable(ROUTE_LAN_IMPORT) {
                                LanImportScreen(
                                    viewModel = viewModel,
                                    onClose = { navController.popBackStack() }
                                )
                            }
                            composable(ROUTE_SETTINGS) {
                                SettingsScreen(
                                    viewModel = viewModel,
                                    onOpenAbout = { navController.navigate(ROUTE_ABOUT) }
                                )
                            }
                            composable(ROUTE_LOGS) {
                                LogsScreen(viewModel = viewModel)
                            }
                            composable(ROUTE_ABOUT) {
                                AboutScreen(
                                    onOpenLicense = { navController.navigate("$ROUTE_LEGAL/license") },
                                    onOpenPrivacy = { navController.navigate("$ROUTE_LEGAL/privacy") },
                                    onOpenDisclaimer = { navController.navigate("$ROUTE_LEGAL/disclaimer") },
                                    onBack = { navController.popBackStack() }
                                )
                            }
                            composable("$ROUTE_LEGAL/{docType}") { entry ->
                                val docType = entry.arguments?.getString("docType") ?: "disclaimer"
                                LegalDocScreen(
                                    docType = docType,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshLocalState()
    }

    companion object {
        private const val ROUTE_HOME = "home"
        private const val ROUTE_MODELS = "models"
        private const val ROUTE_ACCOUNTS = "accounts"
        private const val ROUTE_LAN_IMPORT = "lan_import"
        private const val ROUTE_SETTINGS = "settings"
        private const val ROUTE_LOGS = "logs"
        private const val ROUTE_ABOUT = "about"
        private const val ROUTE_LEGAL = "legal"
    }
}
