package com.zmail.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class BodyRenderStateTest {
    @Test fun aLateLoadingSignalCannotHideRenderedContent() {
        val state = BodyRenderState()
        state.visible()
        state.showProgress()
        assertEquals(BodyRenderState.Phase.VISIBLE, state.phase)
    }

    @Test fun aFailedPageStaysRetryableEvenIfItsErrorDocumentCommits() {
        val state = BodyRenderState()
        state.showProgress()
        assertEquals(BodyRenderState.Phase.LOADING, state.phase)
        state.fail()
        state.visible()
        assertEquals(BodyRenderState.Phase.FAILED, state.phase)
    }
}
