package com.zmail.feature.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.zmail.core.designsystem.LocalMailLayout
import com.zmail.core.designsystem.ZmailTheme

@Composable
internal fun MailboxDrawer(
    drawerState: DrawerState,
    folderWidth: Int,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    val colors = ZmailTheme.colors
    if (folderWidth > 0) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(folderWidth.dp).fillMaxHeight().background(colors.card).statusBarsPadding()) {
                drawerContent()
            }
            VerticalDivider(color = colors.cardBorder)
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        }
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                // Keep the sheet's measured width and anchors while closed. Subscribe to
                // mailbox rows only when users open it or start dragging it into view.
                var width by remember { mutableIntStateOf(0) }
                val visible by remember(drawerState) {
                    derivedStateOf {
                        drawerState.isOpen || drawerState.targetValue == DrawerValue.Open ||
                            (width > 0 && drawerState.currentOffset > -width + 0.5f)
                    }
                }
                ModalDrawerSheet(
                    drawerState = drawerState, // Material handles system and predictive Back before the inbox.
                    modifier = Modifier.width(maxOf(304, LocalMailLayout.current.folderWidth).dp)
                        .onSizeChanged { width = it.width },
                    drawerContainerColor = colors.card
                ) {
                    if (visible) drawerContent()
                }
            },
            content = content
        )
    }
}
