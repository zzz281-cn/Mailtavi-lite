package com.zmail

import android.app.ActivityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zmail.core.designsystem.LocalMailLayout
import kotlinx.coroutines.delay

/**
 * Only the selected page is measured and placed. Briefly retain recently visited phone
 * pages so rapid switches reuse their composition. Unvisited pages cost no startup work.
 */
@Composable
internal fun HomeTabs(selected: TopTab, content: @Composable (TopTab) -> Unit) {
    val pages = rememberSaveableStateHolder()
    val context = LocalContext.current
    val lowRam = remember(context) { context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }
    if (lowRam || LocalMailLayout.current.rail > 0) {
        pages.SaveableStateProvider(selected.route) { content(selected) }
        return
    }

    val parent = LocalLifecycleOwner.current
    Layout(content = {
        for (tab in TopTab.entries) key(tab) {
            val active = tab == selected
            var retained by remember { mutableStateOf(false) }
            if (active || retained) {
                LaunchedEffect(active) {
                    if (!active) delay(5_000L) // Match the mailbox flows' subscription timeout.
                    retained = active
                }
                val owner = remember(parent) { TabLifecycle(parent, active) }
                DisposableEffect(owner) {
                    parent.lifecycle.addObserver(owner)
                    onDispose { owner.dispose() }
                }
                SideEffect { owner.setActive(active) }
                Box(Modifier.layoutId(tab)) {
                    CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                        pages.SaveableStateProvider(tab.route) { content(tab) }
                    }
                }
            }
        }
    }) { children, constraints ->
        val page = children.first { it.layoutId == selected }.measure(constraints)
        layout(page.width, page.height) { page.placeRelative(0, 0) }
    }
}

/** Hidden screens stop lifecycle-aware collection and release their Back callbacks. */
internal class TabLifecycle(
    private val parent: LifecycleOwner,
    private var active: Boolean,
    registry: (LifecycleOwner) -> LifecycleRegistry = { LifecycleRegistry(it) }
) : LifecycleOwner, LifecycleEventObserver {
    override val lifecycle = registry(this)

    fun setActive(value: Boolean) {
        active = value
        val limit = if (active) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
        val target = minOf(parent.lifecycle.currentState, limit)
        val current = lifecycle.currentState
        if (current == Lifecycle.State.DESTROYED || current == target) return
        // A page detached before its parent starts has never received ON_CREATE.
        if (current == Lifecycle.State.INITIALIZED && target == Lifecycle.State.DESTROYED) return
        lifecycle.currentState = target
    }

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) = setActive(active)

    fun dispose() {
        parent.lifecycle.removeObserver(this)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) lifecycle.currentState = Lifecycle.State.DESTROYED
    }
}
