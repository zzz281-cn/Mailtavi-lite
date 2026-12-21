package com.zmail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Drafts
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zmail.core.designsystem.*

@Composable
internal fun TabletFrame(
    route: String?,
    unread: Int,
    onSelect: (TopTab) -> Unit,
    onCompose: () -> Unit,
    inbox: @Composable (Int) -> Unit,
    focusReading: Boolean,
    content: @Composable () -> Unit
) {
    val colors = ZmailTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.canvas).windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        val layout = MailLayout(maxWidth.value.toInt(), maxHeight.value.toInt(), LocalDensity.current.fontScale)
        val reading = route == READER_ROUTE
        val inMail = reading || route == TopTab.INBOX.route
        val mainTab = TopTab.entries.any { it.route == route }
        val showRail = layout.rail > 0 && (mainTab || reading)
        CompositionLocalProvider(LocalMailLayout provides layout) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f).fillMaxWidth()
                    .then(if (showRail) Modifier.navigationBarsPadding() else Modifier)) {
                    if (showRail) {
                        MailRail(if (reading) TopTab.INBOX.route else route, unread, onSelect, onCompose)
                        VerticalDivider(color = colors.cardBorder)
                    }
                    if (layout.split && inMail && !(reading && focusReading)) {
                        Box(Modifier.width((layout.list + layout.folders).dp).fillMaxHeight().clipToBounds()) {
                            inbox(layout.folders)
                        }
                        VerticalDivider(color = colors.cardBorder)
                    }
                    val limit = when (route) {
                        TopTab.ACCOUNTS.route -> 1260
                        TopTab.SETTINGS.route -> if (layout.dualSettings) 1160 else 720
                        TopTab.MAINTENANCE.route -> if (layout.dualMaintenance) 1200 else 760
                        "tempmail", "rules" -> 760
                        READER_ROUTE -> 900
                        else -> if (route?.startsWith("composer") == true) 1160 else 1260
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = limit.dp).fillMaxSize()) { content() }
                    }
                }
                if (mainTab && !showRail) ZmailBottomBar(route, unread, onSelect)
            }
        }
    }
}

@Composable
private fun MailRail(route: String?, unread: Int, select: (TopTab) -> Unit, compose: () -> Unit) {
    val c = ZmailTheme.colors
    val compact = LocalMailLayout.current.compactRail
    Column(
        Modifier.width(LocalMailLayout.current.rail.dp).fillMaxHeight().background(c.card)
            .statusBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!compact) {
            ZmailBrandMark(size = 40.dp)
            Spacer(Modifier.height(24.dp))
        }
        FilledTonalIconButton(onClick = compose, modifier = Modifier.size(50.dp), shape = RoundedCornerShape(16.dp)) {
            Icon(Icons.Rounded.Edit, "写邮件", tint = c.primary)
        }
        Spacer(Modifier.height(24.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            TopTab.entries.forEach { tab ->
                val active = tab.route == route
                val tint = if (active) Color.White else c.inkSecondary
                Column(
                    modifier = Modifier.width(62.dp).clip(RoundedCornerShape(18.dp))
                        .then(if (active) Modifier.background(zmailAccentGradient()) else Modifier)
                        .selectable(active, role = Role.Tab, onClick = { select(tab) })
                        .padding(vertical = if (compact) 12.dp else 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    BadgedBox(badge = {
                        if (tab == TopTab.INBOX && unread > 0) Badge(containerColor = c.rose, contentColor = Color.White) {
                            Text(if (unread > 99) "99+" else unread.toString())
                        }
                    }) {
                        Icon(if (active) tab.selectedIcon else tab.unselectedIcon, if (compact) tab.label else null, tint = tint)
                    }
                    if (!compact) Text(tab.label, color = tint, style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
internal fun ReadingPlaceholder(compose: () -> Unit) {
    val c = ZmailTheme.colors
    Box(Modifier.fillMaxSize().padding(18.dp).statusBarsPadding().background(c.card, ZmailCardShape),
        contentAlignment = Alignment.Center) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(90.dp).rotate(-12f).background(c.indigoSoft, RoundedCornerShape(26.dp)))
                Box(Modifier.size(84.dp).rotate(8f).background(zmailAccentGradient(), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Drafts, null, tint = Color.White, modifier = Modifier.size(44.dp))
                }
            }
            Text("选择一封邮件", style = MaterialTheme.typography.titleLarge, color = c.inkPrimary)
            Text("点击左侧邮件，在这里阅读和回复", color = c.inkSecondary, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = compose) {
                Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("写邮件")
            }
        }
    }
}
