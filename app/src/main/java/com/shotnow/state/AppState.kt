package com.shotnow.state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object AppState {
    private val _regionBallRunning = MutableStateFlow(false)
    val regionBallRunning = _regionBallRunning.asStateFlow()

    private val _fullscreenBallRunning = MutableStateFlow(false)
    val fullscreenBallRunning = _fullscreenBallRunning.asStateFlow()

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected = _accessibilityConnected.asStateFlow()

    val anyBallRunning: Boolean
        get() = _regionBallRunning.value || _fullscreenBallRunning.value

    fun setRegionBallRunning(value: Boolean) {
        _regionBallRunning.value = value
    }

    fun setFullscreenBallRunning(value: Boolean) {
        _fullscreenBallRunning.value = value
    }

    fun setAccessibilityConnected(value: Boolean) {
        _accessibilityConnected.value = value
    }
}
