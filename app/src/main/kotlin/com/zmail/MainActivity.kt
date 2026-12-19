package com.zmail

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.zmail.core.designsystem.ZmailDesignTheme
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.model.ComposeMode
import com.zmail.core.model.ThemeMode
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.storage.ZmailSettingsSnapshot
import com.zmail.core.sync.ZmailNotifications
import com.zmail.feature.accounts.AccountsScreen
import com.zmail.feature.composer.ComposerScreen
import com.zmail.feature.inbox.InboxScreen
import com.zmail.feature.maintenance.MailRulesScreen
import com.zmail.feature.maintenance.MaintenanceScreen
import com.zmail.feature.maintenance.TempMailScreen
import com.zmail.feature.reader.ReaderScreen
import com.zmail.feature.settings.SettingsScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

private enum class TopTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    INBOX("inbox", "收件箱", Icons.Filled.Inbox, Icons.Outlined.Inbox),
    ACCOUNTS("accounts", "账号库", Icons.Filled.ManageAccounts, Icons.Outlined.ManageAccounts),
    MAINTENANCE("maintenance", "维护", Icons.Filled.Build, Icons.Outlined.Build),
    SETTINGS("settings", "设置", Icons.Filled.Settings, Icons.Outlined.Settings)
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var appPreferences: AppPreferences
    @Inject lateinit var database: ZmailDatabase
    private var pendingOAuthCallback by mutableStateOf<String?>(null)
    private var pendingOpenMessageId by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        captureIntentExtras(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        setContent {
            val loadedSettings by appPreferences.settingsFlow.collectAsStateWithLifecycle(initialValue = null)
            val settings = loadedSettings ?: ZmailSettingsSnapshot()
            val isDark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            var lockInitialized by remember { mutableStateOf(false) }
            var isLocked by remember { mutableStateOf(false) }
            var lastBackgroundedAtMs by remember { mutableStateOf(0L) }
            val lifecycleOwner = LocalLifecycleOwner.current

            LaunchedEffect(loadedSettings) {
                val real = loadedSettings ?: return@LaunchedEffect
                if (!lockInitialized) {
                    lockInitialized = true
                    val hasAuth = real.appLockPinHash.isNotBlank() || isBiometricAvailable(this@MainActivity)
                    if (real.appLockEnabled && hasAuth) {
                        isLocked = true
                    }
                } else if (!real.appLockEnabled) {
                    isLocked = false
                }
            }

            DisposableEffect(lifecycleOwner, settings.appLockEnabled, settings.appLockTimeoutSec, settings.appLockPinHash) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> {
                            lastBackgroundedAtMs = SystemClock.elapsedRealtime()
                        }
                        Lifecycle.Event.ON_START -> {
                            val hasAuth = settings.appLockPinHash.isNotBlank() || isBiometricAvailable(this@MainActivity)
                            if (settings.appLockEnabled && hasAuth && lastBackgroundedAtMs > 0L) {
                                val elapsed = SystemClock.elapsedRealtime() - lastBackgroundedAtMs
                                if (elapsed >= settings.appLockTimeoutSec * 1000L) {
                                    isLocked = true
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            DisposableEffect(isLocked) {
                if (isLocked) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                onDispose {}
            }

            val view = LocalView.current
            if (!view.isInEditMode) {
                DisposableEffect(isDark) {
                    enableEdgeToEdge(
                        statusBarStyle = if (isDark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                        navigationBarStyle = if (isDark) SystemBarStyle.dark(0xFF131A26.toInt())
                        else SystemBarStyle.light(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt())
                    )
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !isDark
                    controller.isAppearanceLightNavigationBars = !isDark
                    onDispose {}
                }
            }
            ZmailDesignTheme(themeMode = settings.themeMode) {
                if (loadedSettings == null) {
                    Box(modifier = Modifier.fillMaxSize().background(ZmailTheme.colors.canvas))
                    return@ZmailDesignTheme
                }
                val p0UnreadCount by database.messageDao().observeP0UnreadCount()
                    .collectAsStateWithLifecycle(initialValue = 0)
                val navController = rememberNavController()
                val backStack by navController.currentBackStackEntryAsState()
                val currentRoute = backStack?.destination?.route
                val showBottomBar = TopTab.entries.any { it.route == currentRoute }
                var pendingOpenAccount by remember { mutableStateOf<Pair<Long, String>?>(null) }

                LaunchedEffect(pendingOAuthCallback) {
                    if (pendingOAuthCallback != null && currentRoute != TopTab.MAINTENANCE.route) {
                        navController.navigate(TopTab.MAINTENANCE.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }

                LaunchedEffect(pendingOpenMessageId) {
                    val msgId = pendingOpenMessageId ?: return@LaunchedEffect
                    if (msgId > 0L) {
                        navController.navigate("reader/$msgId") {
                            launchSingleTop = true
                        }
                    }
                    pendingOpenMessageId = null
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = ZmailTheme.colors.canvas,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        if (showBottomBar) {
                            ZmailBottomBar(
                                currentRoute = currentRoute,
                                inboxUnreadCount = p0UnreadCount,
                                onSelect = { tab ->
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            )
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
                                    },
                                    onOpenTempMail = { navController.navigate("tempmail") },
                                    onOpenRules = { navController.navigate("rules") },
                                    pendingOpenAccount = pendingOpenAccount,
                                    onConsumeOpenAccount = { pendingOpenAccount = null }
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
                                AccountsScreen(
                                    onOpenAccount = { accountId, email ->
                                        pendingOpenAccount = accountId to email
                                        navController.navigate(TopTab.INBOX.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                )
                            }
                            composable(TopTab.MAINTENANCE.route) {
                                MaintenanceScreen(
                                    pendingOAuthCallbackUrl = pendingOAuthCallback,
                                    onConsumeOAuthCallback = { pendingOAuthCallback = null },
                                    onOpenTempMail = { navController.navigate("tempmail") },
                                    onOpenRules = { navController.navigate("rules") }
                                )
                            }
                            composable(TopTab.SETTINGS.route) {
                                SettingsScreen(
                                    onOpenTempMail = { navController.navigate("tempmail") },
                                    onOpenRules = { navController.navigate("rules") }
                                )
                            }
                            composable("tempmail") {
                                TempMailScreen(onBack = { navController.popBackStack() })
                            }
                            composable("rules") {
                                MailRulesScreen(onBack = { navController.popBackStack() })
                            }
                        }
                    }
                }
                    if (isLocked) {
                        AppLockOverlay(
                            pinHash = settings.appLockPinHash,
                            pinSalt = settings.appLockPinSalt,
                            onUnlocked = { isLocked = false }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureIntentExtras(intent)
    }

    private fun captureIntentExtras(intent: Intent?) {
        if (intent == null) return
        val data = intent.data
        if (data != null && data.scheme == "zmail" && data.host == "oauth" && data.path?.startsWith("/callback") == true) {
            pendingOAuthCallback = data.toString()
        }
        val msgId = intent.getLongExtra(ZmailNotifications.EXTRA_MESSAGE_ID, -1L)
        if (msgId > 0L) {
            pendingOpenMessageId = msgId
        }
    }
}

@Composable
private fun ZmailBottomBar(
    currentRoute: String?,
    inboxUnreadCount: Int = 0,
    onSelect: (TopTab) -> Unit
) {
    val colors = ZmailTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.card
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TopTab.entries.forEach { tab ->
                    val selected = currentRoute == tab.route
                    val tint = if (selected) colors.primary else colors.inkMuted
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(tab) }
                            )
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(52.dp)
                                .height(30.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (selected) colors.primarySoft else Color.Transparent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier.size(21.dp)
                            )
                            if (tab == TopTab.INBOX && inboxUnreadCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(end = 4.dp, top = 1.dp)
                                        .background(colors.rose, RoundedCornerShape(999.dp))
                                        .padding(horizontal = 4.5.dp, vertical = 1.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (inboxUnreadCount > 99) "99+" else "$inboxUnreadCount",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) colors.primary else colors.inkSecondary
                        )
                    }
                }
            }
        }
    }
}
