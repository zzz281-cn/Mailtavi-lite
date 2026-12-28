package com.zmail.feature.reader

import android.app.Activity
import android.os.SystemClock
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zmail.core.security.BodyResourceBinding
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.security.HtmlSanitizer
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

class BodyViewTestActivity : Activity() {
    private var webView: WebView? = null

    internal fun show(token: String, store: BodyTokenStore, state: BodyRenderState,
                      dark: Boolean, requests: AtomicInteger) {
        val old = webView
        val view = createMailView(this, token, store, dark, 115, state, {
            requests.incrementAndGet()
            null
        }, { error("Unexpected link") })
        webView = view
        setContentView(view)
        old?.destroy()
        assertFalse(view.settings.javaScriptEnabled)
        assertFalse(view.settings.allowFileAccess)
        assertFalse(view.settings.allowContentAccess)
        assertEquals(115, view.settings.textZoom)
    }

    override fun onDestroy() {
        webView?.let { view ->
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroy()
        }
        super.onDestroy()
    }
}

@RunWith(AndroidJUnit4::class)
class MailBodyViewTest {
    private val store = BodyTokenStore()
    private val requests = AtomicInteger()
    private fun putBody(html: String, remote: List<String> = emptyList()): String {
        val token = store.generateToken()
        val content = html.replace("TOKEN", token).encodeToByteArray()
        store.put(BodyResourceBinding(token, 1, content, emptyList(), emptyMap(), remote))
        return token
    }

    private fun ActivityScenario<BodyViewTestActivity>.render(token: String, dark: Boolean = false): BodyRenderState.Phase {
        val state = BodyRenderState()
        onActivity { it.show(token, store, state, dark, requests) }
        val timeout = SystemClock.elapsedRealtime() + 12_000
        while (state.phase == BodyRenderState.Phase.STARTING && SystemClock.elapsedRealtime() < timeout) {
            SystemClock.sleep(40)
        }
        return state.phase
    }

    @Test fun expiredPageCanReloadWithANewBinding() {
        ActivityScenario.launch(BodyViewTestActivity::class.java).use { screen ->
            val token = putBody("<p>Old page</p>")
            store.remove(token)
            assertEquals(BodyRenderState.Phase.FAILED, screen.render(token))
            val updated = putBody("<html><head></head><body>正文已重新载入</body></html>")
            assertEquals(BodyRenderState.Phase.VISIBLE, screen.render(updated, dark = true))
            assertEquals(0, requests.get())
        }
    }

    @Test fun missingImagesNeverReplaceReadableTextWithAnError() {
        val origin = HtmlSanitizer.BODY_ORIGIN
        val other = putBody("<p>Other</p>", listOf("https://example.invalid/other"))
        val token = putBody("""<p>Visible text</p><img src="$origin/cid/TOKEN/absent">
            <img src="$origin/remote/$other/0"><img src="$origin/remote/TOKEN/0">""",
            listOf("https://example.invalid/allowed"))
        ActivityScenario.launch(BodyViewTestActivity::class.java).use { screen ->
            assertEquals(BodyRenderState.Phase.VISIBLE, screen.render(token))
            val timeout = SystemClock.elapsedRealtime() + 2_000
            while (requests.get() == 0 && SystemClock.elapsedRealtime() < timeout) SystemClock.sleep(40)
            assertEquals(1, requests.get())
        }
    }
}
