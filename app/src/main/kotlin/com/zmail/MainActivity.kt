package com.zmail

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.zmail.core.model.ComposeMode
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.ZmailSettingsSnapshot
import com.zmail.feature.accounts.AccountsScreen
import com.zmail.feature.composer.ComposerScreen
import com.zmail.feature.inbox.InboxScreen
import com.zmail.feature.maintenance.MaintenanceScreen
import com.zmail.feature.reader.ReaderScreen
import com.zmail.feature.settings.SettingsScreen
import com.zmail.ui.theme.ZmailTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

private enum class TopTab(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    INBOX("inbox", "收件箱", Icons.Default.Inbox),
    ACCOUNTS("accounts", "账号库", Icons.Default.ManageAccounts),
    MAINTENANCE("maintenance", "维护", Icons.Default.Build),
    SETTINGS("settings", "设置", Icons.Default.Settings)
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var appPreferences: AppPreferences
    private var pendingOAuthCallback by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        captureOAuthCallback(intent)
        enableEdgeToEdge()
        setContent {
            val settings by appPreferences.settingsFlow.collectAsStateWithLifecycle(initialValue = ZmailSettingsSnapshot())
            ZmailTheme(themeMode = settings.themeMode) {
                val navController = rememberNavController()
                val backStack by navController.currentBackStackEntryAsState()
                val currentRoute = backStack?.destination?.route
                val showBottomBar = TopTab.entries.any { it.route == currentRoute }

                LaunchedEffect(pendingOAuthCallback) {
                    if (pendingOAuthCallback != null && currentRoute != TopTab.MAINTENANCE.route) {
                        navController.navigate(TopTab.MAINTENANCE.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        if (showBottomBar) {
                            NavigationBar {
                                TopTab.entries.forEach { tab ->
                                    NavigationBarItem(
                                        selected = currentRoute == tab.route,
                                        onClick = {
                                            navController.navigate(tab.route) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                        label = { Text(tab.label) }
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding())) {
                        NavHost(
                            navController = navController,
                            startDestination = TopTab.INBOX.route
                        ) {
                            composable(TopTab.INBOX.route) {
                                InboxScreen(
                                    onOpenMessage = { messageId ->
                                        navController.navigate("reader/$messageId")
                                    },
                                    onNavigateToAccounts = {
                                        navController.navigate(TopTab.ACCOUNTS.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    onCompose = {
                                        navController.navigate("composer?mode=${ComposeMode.NEW.name}&replyMessageId=-1")
                                    }
                                )
                            }
                            composable(
                                route = "reader/{messageId}",
                                arguments = listOf(navArgument("messageId") { type = NavType.LongType })
                            ) {
                                ReaderScreen(
                                    onBack = { navController.popBackStack() },
                                    onReply = { messageId, mode ->
                                        navController.navigate("composer?mode=${mode.name}&replyMessageId=$messageId")
                                    }
                                )
                            }
                            composable(
                                route = "composer?mode={mode}&replyMessageId={replyMessageId}",
                                arguments = listOf(
                                    navArgument("mode") { type = NavType.StringType; defaultValue = ComposeMode.NEW.name },
                                    navArgument("replyMessageId") { type = NavType.LongType; defaultValue = -1L }
                                )
                            ) {
                                ComposerScreen(onClose = { navController.popBackStack() })
                            }
                            composable(TopTab.ACCOUNTS.route) {
                                AccountsScreen()
                            }
                            composable(TopTab.MAINTENANCE.route) {
                                MaintenanceScreen(
                                    pendingOAuthCallbackUrl = pendingOAuthCallback,
                                    onConsumeOAuthCallback = { pendingOAuthCallback = null }
                                )
                            }
                            composable(TopTab.SETTINGS.route) {
                                SettingsScreen()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureOAuthCallback(intent)
    }

    private fun captureOAuthCallback(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "zmail" && data.host == "oauth" && data.path?.startsWith("/callback") == true) {
            pendingOAuthCallback = data.toString()
        }
    }
}
