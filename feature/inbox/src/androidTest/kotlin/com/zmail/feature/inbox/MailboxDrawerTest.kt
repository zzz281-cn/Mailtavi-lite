package com.zmail.feature.inbox

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

class DrawerTestActivity : ComponentActivity() {
    var drawer: DrawerState? = null
    var open: (() -> Unit)? = null
    var drawerContentActive = false
    var inboxBackCount = 0
    internal val pages = InboxPages()
    internal val starts = kotlinx.coroutines.flow.MutableSharedFlow<InboxPages>(extraBufferCapacity = 1)
    internal val completions = kotlinx.coroutines.flow.MutableSharedFlow<InboxPages>(extraBufferCapacity = 1)
    internal val list = LazyListState(40, 11)
    val firstId = androidx.compose.runtime.mutableLongStateOf(100L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state = rememberDrawerState(DrawerValue.Closed)
            val scope = rememberCoroutineScope()
            SideEffect {
                drawer = state
                open = { scope.launch { state.open() } }
            }
            BackHandler { inboxBackCount++ }
            MailboxDrawer(
                drawerState = state,
                folderWidth = 0,
                drawerContent = {
                    DisposableEffect(Unit) {
                        drawerContentActive = true
                        onDispose { drawerContentActive = false }
                    }
                    Text("Mailboxes")
                }
            ) {
                ScrollAfterSync(pages, list, completions, active = true, refreshStarts = starts) { firstId.longValue }
                val head = firstId.longValue
                LazyColumn(state = list) {
                    items(200, key = { head + it }) { Text("Message ${head + it}") }
                }
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class MailboxDrawerTest {
    private fun ActivityScenario<DrawerTestActivity>.awaitState(open: Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        var settled = false
        while (!settled && SystemClock.elapsedRealtime() < deadline) {
            onActivity { activity ->
                val drawer = activity.drawer ?: return@onActivity
                settled = drawer.currentOffset.isFinite() && !drawer.isAnimationRunning &&
                    drawer.isOpen == open && activity.drawerContentActive == open
            }
            if (!settled) SystemClock.sleep(30)
        }
        assertTrue("Drawer did not settle with open=$open", settled)
    }

    @Test fun syncResetsOnlyTheListThatStartedIt() {
        ActivityScenario.launch(DrawerTestActivity::class.java).use { screen ->
            screen.awaitState(false)
            screen.onActivity {
                assertEquals(1, it.completions.subscriptionCount.value)
                assertTrue(it.completions.tryEmit(InboxPages()))
            }
            val device = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            device.waitForIdleSync()
            screen.onActivity {
                assertEquals(40, it.list.firstVisibleItemIndex)
                assertTrue(it.completions.tryEmit(it.pages))
            }
            device.waitForIdleSync()
            screen.onActivity {
                assertEquals(0, it.list.firstVisibleItemIndex)
                assertEquals(0, it.list.firstVisibleItemScrollOffset)
                // Simulate the Paging snapshot arriving after the completion event.
                it.firstId.longValue = 97L
            }
            device.waitForIdleSync()
            screen.onActivity {
                assertEquals(0, it.list.firstVisibleItemIndex)
                assertEquals(0, it.list.firstVisibleItemScrollOffset)
                assertEquals(97L, it.list.layoutInfo.visibleItemsInfo.first().key)
            }
        }
    }

    @Test fun manualRefreshFollowsDelayedArrivalUntilUserDragsAway() {
        ActivityScenario.launch(DrawerTestActivity::class.java).use { screen ->
            screen.awaitState(false)
            val device = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            screen.onActivity {
                assertTrue(it.starts.tryEmit(it.pages))
            }
            device.waitForIdleSync()
            screen.onActivity {
                assertEquals(0, it.list.firstVisibleItemIndex)
                // Simulate delayed new email arriving while sync is still running.
                it.firstId.longValue = 95L
            }
            device.waitForIdleSync()
            screen.onActivity {
                assertEquals(0, it.list.firstVisibleItemIndex)
                assertEquals(95L, it.list.layoutInfo.visibleItemsInfo.first().key)
                // Simulate user dragging away during the in-flight sync.
                it.list.requestScrollToItem(30)
            }
            device.waitForIdleSync()
            screen.onActivity {
                val dragSource = it.list.interactionSource as? androidx.compose.foundation.interaction.MutableInteractionSource
                dragSource?.tryEmit(androidx.compose.foundation.interaction.DragInteraction.Start())
            }
            device.waitForIdleSync()
            screen.onActivity {
                assertTrue(it.completions.tryEmit(it.pages))
                it.firstId.longValue = 92L
            }
            device.waitForIdleSync()
            screen.onActivity {
                assertTrue("User must not be yanked back to top after dragging away", it.list.firstVisibleItemIndex >= 20)
            }
        }
    }

    @Test fun backClosesDrawerFirstAndReleasesOffscreenMailboxRows() {
        ActivityScenario.launch(DrawerTestActivity::class.java).use { screen ->
            screen.awaitState(open = false)
            repeat(2) {
                screen.onActivity { it.open!!.invoke() }
                screen.awaitState(open = true)
                screen.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                screen.awaitState(open = false)
                screen.onActivity { assertEquals(0, it.inboxBackCount) }
            }
            screen.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            screen.onActivity { assertEquals(1, it.inboxBackCount) }
        }
    }
}
