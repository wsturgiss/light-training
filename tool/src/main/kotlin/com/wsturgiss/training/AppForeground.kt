package com.wsturgiss.training

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether Training is in front of the user: false after the phone sleeps or another app opens.
 * Only the current screen is told about a pause, so a session under a [SubScreen] follows this
 * instead. [SubScreen], the session screens and the live heart rate screen report to it.
 */
internal object AppForeground {
    private val _isForeground = MutableStateFlow(false)
    val isForeground: StateFlow<Boolean> = _isForeground.asStateFlow()

    fun onScreenShow() {
        _isForeground.value = true
    }

    fun onAppPause() {
        _isForeground.value = false
    }
}
