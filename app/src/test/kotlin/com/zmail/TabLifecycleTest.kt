package com.zmail

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class TabLifecycleTest {
    private val parent = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    private fun page(active: Boolean): TabLifecycle {
        val child = TabLifecycle(parent, active) { LifecycleRegistry.createUnsafe(it) }
        parent.lifecycle.addObserver(child)
        return child
    }

    @Test fun hiddenTabNeverResumesUntilSelectedAndStopsImmediatelyWhenHidden() {
        parent.lifecycle.currentState = Lifecycle.State.RESUMED
        val tab = page(false)
        val events = mutableListOf<Lifecycle.Event>()
        tab.lifecycle.addObserver(LifecycleEventObserver { _, event -> events += event })
        assertEquals(listOf(Lifecycle.Event.ON_CREATE), events)

        tab.setActive(true)
        tab.setActive(true)
        assertEquals(Lifecycle.State.RESUMED, tab.lifecycle.currentState)
        tab.setActive(false)
        parent.lifecycle.currentState = Lifecycle.State.CREATED
        parent.lifecycle.currentState = Lifecycle.State.RESUMED
        assertEquals(Lifecycle.State.CREATED, tab.lifecycle.currentState)
        assertEquals(listOf(Lifecycle.Event.ON_CREATE, Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME,
            Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP), events)
    }

    @Test fun selectedTabCannotOutliveItsParentOrRestartAfterEviction() {
        val first = page(true)
        val other = page(false)
        parent.lifecycle.currentState = Lifecycle.State.STARTED
        assertEquals(Lifecycle.State.STARTED, first.lifecycle.currentState)
        first.dispose()
        other.setActive(true)
        parent.lifecycle.currentState = Lifecycle.State.RESUMED
        first.setActive(true)
        assertEquals(Lifecycle.State.DESTROYED, first.lifecycle.currentState)
        assertEquals(Lifecycle.State.RESUMED, other.lifecycle.currentState)
        parent.lifecycle.currentState = Lifecycle.State.DESTROYED
        other.dispose()
        assertEquals(Lifecycle.State.DESTROYED, other.lifecycle.currentState)
    }
}
