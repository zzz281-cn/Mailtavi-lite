package com.zmail.feature.composer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// Accessed on the main thread. Only draft reads may supersede another read.
internal class ComposerTasks(private val scope: CoroutineScope, private val onError: (Exception) -> Unit) {
    private val running = MutableStateFlow(false)
    val busy = running.asStateFlow()
    private var current: Job? = null
    private var loading = false

    fun <T> load(read: suspend () -> T, apply: (T) -> Unit) {
        start(replaceable = true) {
            val value = read()
            ensureActive()
            apply(value)
        }
    }

    fun start(replaceable: Boolean = false, action: suspend CoroutineScope.() -> Unit) {
        if (current != null && !(loading && replaceable)) return
        val previous = current
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                onError(e)
            } finally {
                if (current === coroutineContext[Job]) {
                    current = null
                    running.value = false
                }
            }
        }
        current = next
        loading = replaceable
        running.value = true
        previous?.cancel()
        next.start()
    }
}
