package com.zmail

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import com.zmail.core.designsystem.LocalMailLayout
import com.zmail.feature.inbox.InboxViewModel
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.zmail.feature.inbox.rememberInboxListState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.NavType
import com.zmail.core.designsystem.zmailAccentGradient
import com.zmail.core.designsystem.ZmailDesignTheme
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.model.ComposeMode
import com.zmail.core.model.ThemeMode
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.ZmailSettingsSnapshot
import com.zmail.core.sync.ZmailNotifications
import com.zmail.feature.accounts.AccountsScreen
import com.zmail.feature.composer.ComposerScreen
import com.zmail.feature.inbox.InboxScreen
import com.zmail.feature.maintenance.MailRulesScreen
import com.zmail.feature.maintenance.MaintenanceScreen
import com.zmail.feature.maintenance.TempMailScreen
import com.zmail.feature.maintenance.TokenManagerScreen
import com.zmail.feature.reader.ReaderScreen
import com.zmail.feature.settings.SettingsScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

internal const val READER_ROUTE = "reader/{messageId}"

internal enum class TopTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    INBOX("inbox", "收件箱", Icons.Rounded.Inbox, Icons.Outlined.Inbox),
    ACCOUNTS("accounts", "邮箱库", Icons.Rounded.ManageAccounts, Icons.Outlined.ManageAccounts),
    MAINTENANCE("maintenance", "维护", Icons.Rounded.Build, Icons.Outlined.Build),
    SETTINGS("settings", "设置", Icons.Rounded.Settings, Icons.Outlined.Settings)
}

private const val HOME_ROUTE = "home"

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var appPreferences: AppPreferences
    private val lockSession: AppLockSession by viewModels()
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
            val lifecycleOwner = LocalLifecycleOwner.current
            val ready = loadedSettings != null
            val enabled = settings.appLockEnabled
            val timeout = settings.appLockTimeoutSec
            DisposableEffect(lifecycleOwner, ready, enabled, timeout) {
                if (ready && !enabled) lockSession.unlock()
                val observer = LifecycleEventObserver { _, event ->
                    if (!enabled) return@LifecycleEventObserver
                    when (event) {
                        Lifecycle.Event.ON_STOP -> if (!isChangingConfigurations) {
                            lockSession.background(SystemClock.elapsedRealtime(), timeout)
                        }
                        Lifecycle.Event.ON_START -> lockSession.foreground(SystemClock.elapsedRealtime(), timeout)
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            DisposableEffect(ready, enabled) {
                if (!ready || enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
                val navController = rememberNavController()
                val backStack by navController.currentBackStackEntryAsState()
                var homeTab by rememberSaveable { mutableStateOf(TopTab.INBOX) }
                // NavHost publishes its initial entry after composition. Reserve the tab
                // bar on the first home frame so the compose button does not jump.
                val destination = backStack?.destination?.route ?: HOME_ROUTE
                val currentRoute = if (destination == HOME_ROUTE) homeTab.route else destination
                var pendingOAuthEmailHint by remember { mutableStateOf<String?>(null) }
                var focusReading by rememberSaveable { mutableStateOf(false) }
                val protectedState = rememberSaveableStateHolder()
                // Keep navigation and draft ViewModels alive, but do not compose a mailbox,
                // open a notification or process a sign-in response until the user unlocks.
                if (enabled && lockSession.locked) {
                    AppLockOverlay(
                        pinHash = settings.appLockPinHash,
                        pinSalt = settings.appLockPinSalt,
                        pinLength = settings.appLockPinLength,
                        onUnlocked = lockSession::unlock
                    )
                    return@ZmailDesignTheme
                }
                val inboxModel: InboxViewModel = hiltViewModel()
                val unreadBadge by inboxModel.unreadBadge.collectAsStateWithLifecycle()
                LaunchedEffect(currentRoute) {
                    if (currentRoute != READER_ROUTE) focusReading = false
                }
                val focusManager = LocalFocusManager.current
                fun selectTab(tab: TopTab) {
                    if (homeTab != tab) focusManager.clearFocus(force = true)
                    homeTab = tab
                    if (navController.currentDestination?.route != HOME_ROUTE) {
                        navController.popBackStack(HOME_ROUTE, inclusive = false)
                    }
                }
                fun composeMail() {
                    navController.navigate("composer?mode=${ComposeMode.NEW.name}&replyMessageId=-1")
                }
                fun openMessage(id: Long) {
                    if (backStack?.arguments?.getLong("messageId") == id) return
                    navController.navigate("reader/$id") {
                        // Replace the previous detail. Back always returns to the list.
                        if (currentRoute == READER_ROUTE) popUpTo(READER_ROUTE) { inclusive = true }
                    }
                }
                LaunchedEffect(pendingOAuthCallback) {
                    if (pendingOAuthCallback != null && currentRoute != TopTab.MAINTENANCE.route) {
                        selectTab(TopTab.MAINTENANCE)
                    }
                }

                LaunchedEffect(pendingOpenMessageId) {
                    val msgId = pendingOpenMessageId ?: return@LaunchedEffect
                    if (msgId > 0L) {
                        // Preserve the previous destination, including unsent drafts.
                        navController.navigate("reader/$msgId") { launchSingleTop = true }
                    }
                    pendingOpenMessageId = null
                }

                protectedState.SaveableStateProvider("mail") {
                    val inboxState = rememberInboxListState(inboxModel)
                    val inbox: @Composable (Int) -> Unit = { folderWidth ->
                        InboxScreen(
                            onOpenMessage = ::openMessage,
                            onNavigateToAccounts = { selectTab(TopTab.ACCOUNTS) },
                            onCompose = ::composeMail,
                            onOpenTempMail = { navController.navigate("tempmail") },
                            onOpenRules = { navController.navigate("rules") },
                            folderWidth = folderWidth,
                            readingId = backStack?.arguments?.getLong("messageId")?.takeIf { it > 0 },
                            onDismissReader = {
                                if (navController.currentDestination?.route == READER_ROUTE) navController.popBackStack()
                            },
                            inboxState = inboxState,
                            viewModel = inboxModel
                        )
                    }

                    TabletFrame(currentRoute, unreadBadge, { selectTab(it) }, { composeMail() }, inbox, focusReading) {
                        NavHost(
                            navController = navController,
                            startDestination = HOME_ROUTE
                        ) {
                            composable(HOME_ROUTE) {
                                BackHandler(enabled = homeTab != TopTab.INBOX) {
                                    selectTab(TopTab.INBOX)
                                }
                                HomeTabs(homeTab) { tab ->
                                    when (tab) {
                                        TopTab.INBOX -> {
                                            if (LocalMailLayout.current.split) ReadingPlaceholder(::composeMail)
                                            else inbox(0)
                                        }
                                        TopTab.ACCOUNTS -> {
                                            AccountsScreen(
                                                onOpenAccount = { accountId, email ->
                                                    inboxModel.selectAccount(accountId, email, fromLibrary = true)
                                                    selectTab(TopTab.INBOX)
                                                },
                                                onOpenOutlookOAuth = { emailHint ->
                                                    pendingOAuthEmailHint = emailHint
                                                    selectTab(TopTab.MAINTENANCE)
                                                }
                                            )
                                        }
                                        TopTab.MAINTENANCE -> {
                                            MaintenanceScreen(
                                                pendingOAuthCallbackUrl = pendingOAuthCallback.takeIf { homeTab == TopTab.MAINTENANCE },
                                                onConsumeOAuthCallback = { pendingOAuthCallback = null },
                                                pendingOAuthEmailHint = pendingOAuthEmailHint.takeIf { homeTab == TopTab.MAINTENANCE },
                                                onConsumeOAuthEmailHint = { pendingOAuthEmailHint = null },
                                                onOpenTempMail = { navController.navigate("tempmail") },
                                                onOpenRules = { navController.navigate("rules") },
                                                onOpenTokenManager = { navController.navigate("token_manager") }
                                            )
                                        }
                                        TopTab.SETTINGS -> {
                                            SettingsScreen(
                                                onOpenTempMail = { navController.navigate("tempmail") },
                                                onOpenRules = { navController.navigate("rules") }
                                            )
                                        }
                                    }
                                }
                            }
                            composable(
                                route = READER_ROUTE,
                                arguments = listOf(navArgument("messageId") { type = NavType.LongType })
                            ) { entry ->
                                ReaderScreen(
                                    onBack = {
                                        if (navController.currentBackStackEntry == entry) navController.popBackStack()
                                    },
                                    onOpenThreadMessage = ::openMessage,
                                    onDelete = { accountId, id ->
                                        if (navController.currentBackStackEntry == entry) {
                                            inboxModel.deleteMessage(accountId, id)
                                            navController.popBackStack()
                                        }
                                    },
                                    focusReading = focusReading,
                                    onToggleFocus = { focusReading = !focusReading },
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
                            composable("tempmail") {
                                TempMailScreen(onBack = { navController.popBackStack() })
                            }
                            composable("rules") {
                                MailRulesScreen(onBack = { navController.popBackStack() })
                            }
                            composable("token_manager") {
                                TokenManagerScreen(
                                    onBack = { navController.popBackStack() },
                                    onOpenOAuth = { emailHint ->
                                        pendingOAuthEmailHint = emailHint
                                        selectTab(TopTab.MAINTENANCE)
                                    }
                                )
                            }
                        }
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
internal fun ZmailBottomBar(
    currentRoute: String?,
    inboxUnreadCount: Int = 0,
    onSelect: (TopTab) -> Unit
) {
    val colors = ZmailTheme.colors
    val accent = zmailAccentGradient()
    Surface(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(24.dp),
        color = colors.card,
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier.selectableGroup().padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TopTab.entries.forEach { tab ->
                val selected = tab.route == currentRoute
                val tint = if (selected) Color.White else colors.inkSecondary
                Column(
                    modifier = Modifier.weight(1f)
                        .clip(RoundedCornerShape(19.dp))
                        .then(if (selected) Modifier.background(accent) else Modifier)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab) })
                        .heightIn(min = 54.dp)
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(Modifier.width(62.dp).heightIn(min = 28.dp), contentAlignment = Alignment.BottomCenter) {
                        Icon(
                            if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = null, tint = tint, modifier = Modifier.size(22.dp)
                        )
                        if (tab == TopTab.INBOX && inboxUnreadCount > 0) {
                            val badge = RoundedCornerShape(50)
                            val badgeFontSize = with(LocalDensity.current) { 9.5.dp.toSp() }
                            val badgeLineHeight = with(LocalDensity.current) { 11.dp.toSp() }
                            Text(
                                if (inboxUnreadCount > 99) "99+" else inboxUnreadCount.toString(),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = badgeFontSize,
                                    lineHeight = badgeLineHeight
                                ),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.align(Alignment.TopEnd)
                                    .offset(x = 2.dp, y = (-2).dp)
                                    .background(Color(0xFFD81B51), badge)
                                    .border(1.dp, colors.card, badge)
                                    .padding(horizontal = 4.5.dp, vertical = 1.5.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(tab.label, color = tint, maxLines = 1,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}
