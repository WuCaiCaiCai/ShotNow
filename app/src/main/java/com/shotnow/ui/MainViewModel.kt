package com.shotnow.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shotnow.service.FloatingBallService
import com.shotnow.settings.AccessibilityRepair
import com.shotnow.settings.ShotPrefs
import com.shotnow.settings.ThemeColors
import com.shotnow.state.AppState
import com.shotnow.storage.ScreenshotSaver
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MainUiState(
    val regionBallRunning: Boolean = false,
    val fullscreenBallRunning: Boolean = false,
    val overlayGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val autoRepairGranted: Boolean = false,
    val autoRepairEnabled: Boolean = true,
    val sPenOnly: Boolean = false,
    val ballSizeDp: Int = ShotPrefs.DEFAULT_BALL_SIZE,
    val ballOpacity: Int = ShotPrefs.DEFAULT_BALL_OPACITY,
    val themeId: String = ThemeColors.default.id,
    val versionName: String = "",
    val notificationsGranted: Boolean = true,
    val saveDirUri: String? = null,
    val saveDirLabel: String = ScreenshotSaver.DEFAULT_DISPLAY_PATH,
    val saveDirPermissionValid: Boolean = true,
    val fullscreenEditBeforeSave: Boolean = false,
) {
    val anyRunning: Boolean
        get() = regionBallRunning || fullscreenBallRunning
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(MainUiState(versionName = readVersion()))
    val uiState = _uiState.asStateFlow()
    private var repairingAccessibility = false

    init {
        viewModelScope.launch {
            AppState.regionBallRunning.collect { running ->
                _uiState.update { it.copy(regionBallRunning = running) }
            }
        }
        viewModelScope.launch {
            AppState.fullscreenBallRunning.collect { running ->
                _uiState.update { it.copy(fullscreenBallRunning = running) }
            }
        }
        viewModelScope.launch {
            AppState.accessibilityConnected.collect { connected ->
                _uiState.update { it.copy(accessibilityConnected = connected) }
            }
        }
        refresh()
    }

    fun refresh() {
        val app = getApplication<Application>()
        val autoRepairGranted = AccessibilityRepair.hasWritePermission(app)
        val autoRepairEnabled = ShotPrefs.autoRepairEnabled(app)

        if (autoRepairGranted && autoRepairEnabled && !AppState.accessibilityConnected.value) {
            triggerAccessibilityRepair(app)
        }

        val notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

        val saveDirUri = ShotPrefs.saveDirUri(app)
        val saveDirLabel = ScreenshotSaver.formatTreeUriDisplayName(saveDirUri)
        val saveDirValid = ScreenshotSaver.hasPersistedWritePermission(app, saveDirUri)

        _uiState.value = MainUiState(
            regionBallRunning = AppState.regionBallRunning.value,
            fullscreenBallRunning = AppState.fullscreenBallRunning.value,
            overlayGranted = Settings.canDrawOverlays(app),
            accessibilityEnabled = AccessibilityRepair.isReady(app),
            accessibilityConnected = AppState.accessibilityConnected.value,
            autoRepairGranted = autoRepairGranted,
            autoRepairEnabled = autoRepairEnabled,
            sPenOnly = ShotPrefs.sPenOnly(app),
            ballSizeDp = ShotPrefs.ballSize(app),
            ballOpacity = ShotPrefs.ballOpacity(app),
            themeId = ShotPrefs.themeId(app),
            versionName = readVersion(),
            notificationsGranted = notificationsGranted,
            saveDirUri = saveDirUri,
            saveDirLabel = saveDirLabel,
            saveDirPermissionValid = saveDirValid,
            fullscreenEditBeforeSave = ShotPrefs.fullscreenEditBeforeSave(app),
        )
    }

    fun startRegionBall() {
        if (AppState.regionBallRunning.value) return
        val app = getApplication<Application>()
        runCatching {
            ContextCompat.startForegroundService(
                app,
                Intent(app, FloatingBallService::class.java)
                    .setAction(FloatingBallService.ACTION_START_REGION),
            )
        }
    }

    fun stopRegionBall() {
        val app = getApplication<Application>()
        runCatching {
            app.startService(
                Intent(app, FloatingBallService::class.java)
                    .setAction(FloatingBallService.ACTION_STOP_REGION),
            )
        }
    }

    fun startFullscreenBall() {
        if (AppState.fullscreenBallRunning.value) return
        val app = getApplication<Application>()
        runCatching {
            ContextCompat.startForegroundService(
                app,
                Intent(app, FloatingBallService::class.java)
                    .setAction(FloatingBallService.ACTION_START_FULLSCREEN),
            )
        }
    }

    fun stopFullscreenBall() {
        val app = getApplication<Application>()
        runCatching {
            app.startService(
                Intent(app, FloatingBallService::class.java)
                    .setAction(FloatingBallService.ACTION_STOP_FULLSCREEN),
            )
        }
    }

    fun setCustomSaveDir(treeUri: Uri): Boolean {
        val app = getApplication<Application>()
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val persisted = runCatching {
            app.contentResolver.takePersistableUriPermission(treeUri, flags)
            true
        }.getOrDefault(false)
        if (!persisted) return false

        val oldUri = ShotPrefs.saveDirUri(app)
        if (!oldUri.isNullOrBlank() && oldUri != treeUri.toString()) {
            runCatching {
                app.contentResolver.releasePersistableUriPermission(Uri.parse(oldUri), flags)
            }
        }

        val uriStr = treeUri.toString()
        ShotPrefs.setSaveDirUri(app, uriStr)
        _uiState.update {
            it.copy(
                saveDirUri = uriStr,
                saveDirLabel = ScreenshotSaver.formatTreeUriDisplayName(uriStr),
                saveDirPermissionValid = ScreenshotSaver.hasPersistedWritePermission(app, uriStr),
            )
        }
        return true
    }

    fun resetSaveDir() {
        val app = getApplication<Application>()
        val oldUri = ShotPrefs.saveDirUri(app)
        if (!oldUri.isNullOrBlank()) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                app.contentResolver.releasePersistableUriPermission(Uri.parse(oldUri), flags)
            }
        }
        ShotPrefs.setSaveDirUri(app, null)
        _uiState.update {
            it.copy(
                saveDirUri = null,
                saveDirLabel = ScreenshotSaver.DEFAULT_DISPLAY_PATH,
                saveDirPermissionValid = true,
            )
        }
    }

    fun setBallSize(size: Int) {
        val app = getApplication<Application>()
        ShotPrefs.setBallSize(app, size)
        _uiState.update {
            it.copy(
                ballSizeDp = size.coerceIn(ShotPrefs.MIN_BALL_SIZE, ShotPrefs.MAX_BALL_SIZE),
            )
        }
        if (AppState.anyBallRunning) {
            runCatching {
                app.startService(
                    Intent(app, FloatingBallService::class.java)
                        .setAction(FloatingBallService.ACTION_UPDATE_SIZE),
                )
            }
        }
    }

    fun setSPenOnly(value: Boolean) {
        ShotPrefs.setSPenOnly(getApplication(), value)
        _uiState.update { it.copy(sPenOnly = value) }
    }

    fun setFullscreenEditBeforeSave(value: Boolean) {
        ShotPrefs.setFullscreenEditBeforeSave(getApplication(), value)
        _uiState.update { it.copy(fullscreenEditBeforeSave = value) }
    }

    fun setBallOpacity(value: Int) {
        val app = getApplication<Application>()
        ShotPrefs.setBallOpacity(app, value)
        _uiState.update {
            it.copy(
                ballOpacity = value.coerceIn(
                    ShotPrefs.MIN_BALL_OPACITY,
                    ShotPrefs.MAX_BALL_OPACITY,
                ),
            )
        }
        notifyBallAppearance()
    }

    fun setThemeId(id: String) {
        val app = getApplication<Application>()
        ShotPrefs.setThemeId(app, id)
        val theme = ThemeColors.byId(id)
        _uiState.update { it.copy(themeId = theme.id) }
        notifyBallAppearance()
    }

    private fun notifyBallAppearance() {
        if (!AppState.anyBallRunning) return
        val app = getApplication<Application>()
        runCatching {
            app.startService(
                Intent(app, FloatingBallService::class.java)
                    .setAction(FloatingBallService.ACTION_UPDATE_APPEARANCE),
            )
        }
    }

    fun setAutoRepairEnabled(value: Boolean) {
        ShotPrefs.setAutoRepairEnabled(getApplication(), value)
        _uiState.update { it.copy(autoRepairEnabled = value) }
    }

    private fun triggerAccessibilityRepair(app: Application) {
        if (repairingAccessibility) return
        repairingAccessibility = true
        viewModelScope.launch {
            try {
                if (AccessibilityRepair.isServiceRegistered(app)) {
                    AccessibilityRepair.removeService(app)
                    delay(400)
                }
                AccessibilityRepair.ensureEnabled(app)
                delay(1200)
                if (!AppState.accessibilityConnected.value) {
                    AccessibilityRepair.removeService(app)
                    AccessibilityRepair.setGlobalEnabled(app, false)
                    delay(400)
                    AccessibilityRepair.ensureEnabled(app)
                    AccessibilityRepair.setGlobalEnabled(app, true)
                    delay(1200)
                }
            } finally {
                repairingAccessibility = false
                _uiState.update {
                    it.copy(
                        accessibilityEnabled = AccessibilityRepair.isReady(app),
                        accessibilityConnected = AppState.accessibilityConnected.value,
                    )
                }
            }
        }
    }

    private fun readVersion(): String {
        val app = getApplication<Application>()
        return runCatching {
            @Suppress("DEPRECATION")
            app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "1.1.0"
        }.getOrDefault("1.1.0")
    }
}
