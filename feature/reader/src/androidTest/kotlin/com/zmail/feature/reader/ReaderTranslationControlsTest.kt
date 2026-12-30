package com.zmail.feature.reader

import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailDesignTheme
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.model.ThemeMode
import com.zmail.core.model.TranslatedParagraph
import com.zmail.core.model.TranslationDisplayMode
import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationFailure
import com.zmail.core.model.TranslationResult
import com.zmail.core.storage.MessageEntity
import com.zmail.core.sync.LoadedReaderPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

private fun sampleResult(messageId: Long = 101L): TranslationResult = TranslationResult(
    messageId = messageId,
    contentHash = "hash-101",
    engine = TranslationEngine.MLKIT_OFFLINE,
    sourceLanguage = "en",
    targetLanguage = "zh",
    originalSubject = "Security verification",
    translatedSubject = "安全验证",
    paragraphs = listOf(
        TranslatedParagraph(
            original = "Your verification code is G-051234. Please enter it within 10 minutes.",
            translated = "您的验证码是 G-051234，请在 10 分钟内输入。"
        ),
        TranslatedParagraph(
            original = "If you did not request this sign-in, you can safely ignore this email.",
            translated = "如果这不是您本人的登录请求，可以忽略此邮件。"
        )
    ),
    isPartialBody = false,
    fromCache = false
)

class ReaderTranslationControlsActivity : ComponentActivity() {
    var uiState by mutableStateOf(
        ReaderTranslationUiState(
            messageId = 101L,
            contentHash = "hash-101",
            showBar = true,
            displayMode = TranslationDisplayMode.BILINGUAL,
            preferredResultMode = TranslationDisplayMode.BILINGUAL,
            detectedSourceLanguage = "en",
            targetLanguage = "zh",
            engine = TranslationEngine.MLKIT_OFFLINE,
            phase = ReaderTranslationPhase.Ready(sampleResult())
        )
    )
    var settingsExpanded by mutableStateOf(false)
    var retranslateCount by mutableIntStateOf(0)
    var cancelCount by mutableIntStateOf(0)
    var downloadCount by mutableIntStateOf(0)
    var overlayOverride by mutableStateOf<(@androidx.compose.runtime.Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)?>(null)
    var useOverlayOverride by mutableStateOf(false)
    var useReaderContentMode by mutableStateOf(false)
    var toolbarSummary by mutableStateOf(false)
    var detailsOpen by mutableStateOf(false)
    var paneHeightDp by mutableIntStateOf(640)

    private val samplePayload = LoadedReaderPayload(
        message = MessageEntity(
            id = 101L,
            accountId = 1L,
            folderId = 1L,
            uid = 1L,
            uidValidity = 1L,
            fromAddr = "noreply@github.example.invalid",
            fromName = "GitHub Security",
            subject = "Security verification",
            previewText = "Your verification code is G-051234.",
            dateUtc = 1_798_536_600_000L,
            extractedOtp = "G-051234"
        ),
        accountEmail = "synth@example.invalid",
        bodyToken = "tok-101",
        hasBlockedRemoteImages = true,
        attachments = emptyList()
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ZmailDesignTheme(themeMode = ThemeMode.LIGHT) {
                val colors = ZmailTheme.colors
                val current = uiState
                val overlay = if (useOverlayOverride) overlayOverride else readerTranslatingOverlay(true, current.phase)
                val ready = (current.phase as? ReaderTranslationPhase.Ready)?.result
                    ?.takeIf { current.displayMode != TranslationDisplayMode.ORIGINAL }
                if (useReaderContentMode) {
                    val toolsSlot: @androidx.compose.runtime.Composable () -> Unit = {
                        ReaderTools(
                            code = "G-051234",
                            blockedImages = true,
                            sender = "noreply@github.example.invalid",
                            copyCode = {},
                            allowOnce = {},
                            trustSender = {},
                            translationState = current,
                            translationExpanded = settingsExpanded,
                            onToggleTranslationExpanded = { settingsExpanded = !settingsExpanded },
                            onQuickTranslate = { retranslateCount++ },
                            onCancelTranslation = { cancelCount++ },
                            onSelectDisplayMode = { mode -> uiState = uiState.copy(displayMode = mode) }
                        )
                    }
                    val statusSlot: (@androidx.compose.runtime.Composable () -> Unit)? =
                        if (current.needsStatusNotice()) {
                            {
                                TranslationStatusNotice(
                                    state = current,
                                    includeTranslatingProgress = false,
                                    onRetry = { retranslateCount++ },
                                    onDownloadPacks = { downloadCount++ },
                                    onRequestAiConsent = {}
                                )
                            }
                        } else null
                    val barSlot: (@androidx.compose.runtime.Composable () -> Unit)? =
                        if (readerTranslationPanelVisible(showTranslation = true, translationSettingsExpanded = settingsExpanded)) {
                            {
                                ReaderTranslationBar(
                                    state = current,
                                    onSelectSource = { src -> uiState = uiState.copy(sourceLanguageOverride = src) },
                                    onSelectTarget = { tgt -> uiState = uiState.copy(targetLanguage = tgt) },
                                    onSelectEngine = { eng -> uiState = uiState.copy(engine = eng) },
                                    onSelectDisplayMode = { mode -> uiState = uiState.copy(displayMode = mode) },
                                    onTranslate = { retranslateCount++ },
                                    onCancel = { cancelCount++ },
                                    onDownloadPacks = { downloadCount++ },
                                    onRequestAiConsent = {},
                                    showPrimaryAction = false,
                                    showModeControls = false,
                                    showStatusNotice = current.phase is ReaderTranslationPhase.Idle
                                )
                            }
                        } else null
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.canvas)
                            .statusBarsPadding()
                    ) {
                        ReaderContent(
                            payload = samplePayload,
                            thread = emptyList(),
                            onOpenThread = {},
                            onCopySender = {},
                            toolbarSummary = toolbarSummary,
                            details = detailsOpen,
                            setDetails = { detailsOpen = it },
                            tools = toolsSlot,
                            translationStatus = statusSlot,
                            translationBar = barSlot,
                            attachments = null,
                            bodyTopOverlay = overlay,
                            modifier = Modifier.fillMaxWidth().height(paneHeightDp.dp)
                        ) {
                            Text(
                                text = "SLOT BODY",
                                modifier = Modifier.padding(16.dp),
                                color = colors.inkPrimary
                            )
                        }
                    }
                    return@ZmailDesignTheme
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.canvas)
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReaderTools(
                        code = "G-051234",
                        blockedImages = true,
                        sender = "noreply@github.example.invalid",
                        copyCode = {},
                        allowOnce = {},
                        trustSender = {},
                        translationState = current,
                        translationExpanded = settingsExpanded,
                        onToggleTranslationExpanded = { settingsExpanded = !settingsExpanded },
                        onQuickTranslate = { retranslateCount++ },
                        onCancelTranslation = { cancelCount++ },
                        onSelectDisplayMode = { mode -> uiState = uiState.copy(displayMode = mode) }
                    )
                    if (current.needsStatusNotice()) {
                        TranslationStatusNotice(
                            state = current,
                            includeTranslatingProgress = false,
                            onRetry = { retranslateCount++ },
                            onDownloadPacks = { downloadCount++ },
                            onRequestAiConsent = {}
                        )
                    }
                    if (settingsExpanded) {
                        ReaderTranslationBar(
                            state = current,
                            onSelectSource = { src -> uiState = uiState.copy(sourceLanguageOverride = src) },
                            onSelectTarget = { tgt -> uiState = uiState.copy(targetLanguage = tgt) },
                            onSelectEngine = { eng -> uiState = uiState.copy(engine = eng) },
                            onSelectDisplayMode = { mode -> uiState = uiState.copy(displayMode = mode) },
                            onTranslate = { retranslateCount++ },
                            onCancel = { cancelCount++ },
                            onDownloadPacks = { downloadCount++ },
                            onRequestAiConsent = {},
                            showPrimaryAction = false,
                            showModeControls = false,
                            showStatusNotice = current.phase is ReaderTranslationPhase.Idle
                        )
                    }
                    Surface(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        shape = ZmailCardShape,
                        color = colors.card
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (ready != null) {
                                TranslatedMailBody(
                                    result = ready,
                                    displayMode = current.displayMode,
                                    textZoom = 100
                                )
                            } else {
                                Text(
                                    text = "ORIGINAL BODY: Your verification code is G-051234.",
                                    modifier = Modifier.padding(18.dp),
                                    color = colors.inkPrimary
                                )
                            }
                            overlay?.invoke(this)
                        }
                    }
                }
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class ReaderTranslationControlsTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun rootNode(): AccessibilityNodeInfo {
        inst.waitForIdleSync()
        SystemClock.sleep(120)
        return inst.uiAutomation.rootInActiveWindow
            ?: error("No active window root for accessibility inspection")
    }

    private fun awaitCondition(description: String, timeoutMs: Long = 3_000L, check: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            inst.waitForIdleSync()
            if (check()) return
            SystemClock.sleep(60)
        }
        assertTrue("Timed out waiting for: $description", check())
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        out += node
        for (i in 0 until node.childCount) {
            collectNodes(node.getChild(i), out)
        }
    }

    private fun allNodes(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(rootNode(), list)
        return list
    }

    private fun countByText(target: String): Int =
        allNodes().count { it.text?.toString()?.trim() == target }

    private fun findClickableByDescOrText(target: String): AccessibilityNodeInfo? =
        allNodes().firstOrNull {
            val desc = it.contentDescription?.toString()?.trim()
            val text = it.text?.toString()?.trim()
            (desc == target || text == target) && it.isClickable
        } ?: allNodes().firstOrNull {
            val desc = it.contentDescription?.toString()?.trim()
            val text = it.text?.toString()?.trim()
            desc == target || text == target
        }

    private fun clickNode(target: String) {
        val node = findClickableByDescOrText(target)
        assertNotNull("Node '$target' not found", node)
        var cursor: AccessibilityNodeInfo? = node
        while (cursor != null && !cursor.isClickable) {
            cursor = cursor.parent
        }
        assertNotNull("Clickable ancestor for '$target' not found", cursor)
        assertTrue("Click failed for '$target'", cursor!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        inst.waitForIdleSync()
        SystemClock.sleep(180)
    }

    private fun saveScreenshot(name: String) {
        inst.waitForIdleSync()
        SystemClock.sleep(200)
        val bmp: Bitmap? = inst.uiAutomation.takeScreenshot()
        if (bmp != null) {
            val dir = File(inst.targetContext.getExternalFilesDir(null) ?: inst.targetContext.filesDir, "reader_rework")
            dir.mkdirs()
            val file = File(dir, name)
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
    }

    @Test fun readyStateStaysCollapsedWithSingleSwitcherAndReachableRetranslateAndSettings() {
        ActivityScenario.launch(ReaderTranslationControlsActivity::class.java).use { scenario ->
            // 1. Default Ready state: collapsed, single mode switcher (no duplication), retranslate reachable.
            assertEquals(1, countByText("原文"))
            assertEquals(1, countByText("译文"))
            assertEquals(1, countByText("双语"))
            assertEquals("Settings card must start collapsed on Ready", 0, countByText("简体中文"))
            assertNotNull(findClickableByDescOrText("重新翻译"))
            assertNotNull(findClickableByDescOrText("展开翻译设置"))
            saveScreenshot("01_ready_collapsed_bilingual.png")

            // 2. Switch mode: 双语 -> 译文 -> 原文
            clickNode("切换到译文")
            scenario.onActivity { assertEquals(TranslationDisplayMode.TRANSLATED, it.uiState.displayMode) }
            awaitCondition("bilingual original paragraph hidden") {
                countByText("Your verification code is G-051234. Please enter it within 10 minutes.") == 0
            }
            saveScreenshot("02_ready_collapsed_translated.png")

            clickNode("切换到原文")
            scenario.onActivity { assertEquals(TranslationDisplayMode.ORIGINAL, it.uiState.displayMode) }
            awaitCondition("original body and hint visible") {
                val ns = allNodes()
                ns.any { it.text?.toString()?.contains("ORIGINAL BODY") == true } &&
                    ns.any { it.text?.toString()?.contains("当前显示原文") == true }
            }
            saveScreenshot("03_ready_collapsed_original_hint.png")

            // 3. Re-translate is reachable even while collapsed.
            clickNode("重新翻译")
            scenario.onActivity { assertEquals(1, it.retranslateCount) }

            // 4. Expand settings chevron -> shows engine/source/target without duplicating mode switcher.
            clickNode("展开翻译设置")
            scenario.onActivity { assertTrue(it.settingsExpanded) }
            awaitCondition("settings card expanded with target language") {
                countByText("简体中文") == 1
            }
            assertEquals(1, countByText("原文"))
            assertEquals(1, countByText("译文"))
            assertEquals(1, countByText("双语"))
            assertEquals("Duplicate translate button must not appear inside expanded panel", 0, countByText("翻译"))
            saveScreenshot("04_ready_settings_expanded_no_dup.png")

            // 5. Collapse settings chevron again.
            clickNode("收起翻译设置")
            scenario.onActivity { assertFalse(it.settingsExpanded) }
            awaitCondition("settings card collapsed") {
                countByText("简体中文") == 0
            }
        }
    }

    @Test fun failedAndDownloadingPackKeepStatusVisibleAndChevronResponsive() {
        ActivityScenario.launch(ReaderTranslationControlsActivity::class.java).use { scenario ->
            // Failed state (missing language pack)
            scenario.onActivity {
                it.settingsExpanded = false
                it.uiState = it.uiState.copy(
                    phase = ReaderTranslationPhase.Failed(TranslationFailure.MissingModelPack(listOf("en", "zh")))
                )
            }
            inst.waitForIdleSync()
            assertTrue(allNodes().any { it.text?.toString()?.contains("缺少离线语言包") == true })
            assertEquals(0, countByText("简体中文"))
            saveScreenshot("05_failed_collapsed_chevron_works.png")

            // Chevron toggles open and closed honestly on Failed.
            clickNode("展开翻译设置")
            scenario.onActivity { assertTrue(it.settingsExpanded) }
            awaitCondition("failed settings card expanded") {
                countByText("简体中文") == 1
            }
            // Error banner is NOT duplicated inside expanded settings.
            assertEquals(1, allNodes().count { it.text?.toString()?.contains("缺少离线语言包") == true })
            saveScreenshot("05b_failed_expanded_no_dup.png")
            clickNode("收起翻译设置")
            scenario.onActivity { assertFalse(it.settingsExpanded) }
            awaitCondition("failed settings card collapsed") {
                countByText("简体中文") == 0
            }

            // DownloadingPack state
            scenario.onActivity {
                it.uiState = it.uiState.copy(
                    phase = ReaderTranslationPhase.DownloadingPack(listOf("en"))
                )
            }
            awaitCondition("downloading pack notice visible") {
                allNodes().any { it.text?.toString()?.contains("正在下载离线语言包") == true }
            }
            assertNotNull(findClickableByDescOrText("取消翻译"))
            saveScreenshot("06_downloading_collapsed_cancel_visible.png")

            clickNode("展开翻译设置")
            scenario.onActivity { assertTrue(it.settingsExpanded) }
            awaitCondition("downloading settings card expanded") {
                countByText("简体中文") == 1
            }
            clickNode("收起翻译设置")
            scenario.onActivity { assertFalse(it.settingsExpanded) }
            awaitCondition("downloading settings card collapsed") {
                countByText("简体中文") == 0
            }
            clickNode("取消翻译")
            scenario.onActivity { assertEquals(1, it.cancelCount) }
        }
    }

    @Test fun deferredTranslatingOverlayNeverCrashesWhenPhaseChanges() {
        ActivityScenario.launch(ReaderTranslationControlsActivity::class.java).use { scenario ->
            val staleOverlay = readerTranslatingOverlay(
                showTranslation = true,
                phase = ReaderTranslationPhase.Translating("正在翻译 (1/3)…", doneUnits = 1, totalUnits = 3)
            )
            assertNotNull(staleOverlay)
            assertNull(readerTranslatingOverlay(showTranslation = false, phase = ReaderTranslationPhase.Translating("x", 1, 2)))
            assertNull(readerTranslatingOverlay(showTranslation = true, phase = ReaderTranslationPhase.Ready(sampleResult())))

            // Switch state to Idle/Ready while still rendering the previously captured overlay lambda.
            scenario.onActivity {
                it.useOverlayOverride = true
                it.overlayOverride = staleOverlay
                it.uiState = it.uiState.copy(phase = ReaderTranslationPhase.Ready(sampleResult()))
            }
            inst.waitForIdleSync()
            SystemClock.sleep(150)

            scenario.onActivity {
                it.uiState = it.uiState.copy(phase = ReaderTranslationPhase.Idle)
            }
            inst.waitForIdleSync()
        }
    }

    @Test fun landscapeAndShortWindowKeepToolsAndSettingsInSameContainer() {
        ActivityScenario.launch(ReaderTranslationControlsActivity::class.java).use { scenario ->
            // 1. Landscape (toolbarSummary = true): collapsed by default inside ReaderDetails, chevron expands & collapses.
            scenario.onActivity {
                it.useReaderContentMode = true
                it.toolbarSummary = true
                it.paneHeightDp = 220
                it.settingsExpanded = false
                it.detailsOpen = true
                it.uiState = it.uiState.copy(
                    phase = ReaderTranslationPhase.Failed(TranslationFailure.MissingModelPack(listOf("en")))
                )
            }
            awaitCondition("landscape details shows tools and status, settings collapsed") {
                val ns = allNodes()
                ns.any { it.text?.toString()?.contains("缺少离线语言包") == true } &&
                    countByText("简体中文") == 0
            }
            clickNode("展开翻译设置")
            scenario.onActivity { assertTrue(it.settingsExpanded) }
            awaitCondition("landscape details expands translation settings") {
                countByText("简体中文") == 1
            }
            clickNode("收起翻译设置")
            scenario.onActivity { assertFalse(it.settingsExpanded) }
            awaitCondition("landscape details collapses translation settings") {
                countByText("简体中文") == 0
            }

            // 2. Short window (!toolbarSummary && layout.toolsInDetails):
            //    When details sheet is closed, tools/status/settings must NOT render behind the sheet even if expanded=true.
            scenario.onActivity {
                it.toolbarSummary = false
                it.paneHeightDp = 160
                it.settingsExpanded = true
                it.detailsOpen = false
            }
            awaitCondition("short window hides tools, status, and settings behind closed details sheet") {
                val ns = allNodes()
                countByText("简体中文") == 0 &&
                    ns.none { it.text?.toString()?.contains("缺少离线语言包") == true } &&
                    findClickableByDescOrText("收起翻译设置") == null
            }

            //    Opening details brings ALL THREE (tools, status, expanded settings) together inside the sheet.
            scenario.onActivity { it.detailsOpen = true }
            awaitCondition("short window details contains tools, status, and settings together") {
                val ns = allNodes()
                countByText("简体中文") == 1 &&
                    ns.any { it.text?.toString()?.contains("缺少离线语言包") == true } &&
                    findClickableByDescOrText("收起翻译设置") != null
            }
            clickNode("收起翻译设置")
            scenario.onActivity { assertFalse(it.settingsExpanded) }
            awaitCondition("short window details collapses translation settings") {
                countByText("简体中文") == 0
            }
        }
    }
}
