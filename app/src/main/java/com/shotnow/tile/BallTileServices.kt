package com.shotnow.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.shotnow.MainActivity
import com.shotnow.capture.ShotAccessibilityService
import com.shotnow.service.FloatingBallService
import com.shotnow.settings.AccessibilityRepair
import com.shotnow.settings.ShotPrefs
import com.shotnow.state.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

abstract class BaseBallTileService : TileService() {

    protected abstract val runningFlow: StateFlow<Boolean>
    protected abstract val startAction: String
    protected abstract val stopAction: String

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        updateTileState(runningFlow.value)
        collectJob?.cancel()
        collectJob = scope.launch {
            runningFlow.collect { running ->
                updateTileState(running)
            }
        }
    }

    override fun onStopListening() {
        collectJob?.cancel()
        collectJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (runningFlow.value) {
            stopBall()
        } else {
            startBallOrGuide()
        }
    }

    private fun stopBall() {
        runCatching {
            startService(
                Intent(this, FloatingBallService::class.java).setAction(stopAction),
            )
        }
        updateTileState(false)
    }

    private fun startBallOrGuide() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            openMainActivity()
            return
        }

        val accessibilityReady = ShotAccessibilityService.isConnected() ||
            AccessibilityRepair.isReady(this)
        if (!accessibilityReady) {
            val repaired = ShotPrefs.autoRepairEnabled(this) &&
                AccessibilityRepair.hasWritePermission(this) &&
                AccessibilityRepair.ensureEnabled(this)
            if (!repaired) {
                Toast.makeText(this, "请先开启 ShotNow 无障碍服务", Toast.LENGTH_SHORT).show()
                openMainActivity()
                return
            }
        }

        val started = runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, FloatingBallService::class.java).setAction(startAction),
            )
            true
        }.getOrDefault(false)

        if (started) {
            updateTileState(true)
        } else {
            openMainActivity()
        }
    }

    private fun updateTileState(running: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (running) "已开启" else "点击开启"
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        fun requestAllTilesUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, RegionBallTileService::class.java),
                )
            }
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, FullscreenBallTileService::class.java),
                )
            }
        }
    }
}

class RegionBallTileService : BaseBallTileService() {
    override val runningFlow: StateFlow<Boolean>
        get() = AppState.regionBallRunning
    override val startAction: String = FloatingBallService.ACTION_START_REGION
    override val stopAction: String = FloatingBallService.ACTION_STOP_REGION
}

class FullscreenBallTileService : BaseBallTileService() {
    override val runningFlow: StateFlow<Boolean>
        get() = AppState.fullscreenBallRunning
    override val startAction: String = FloatingBallService.ACTION_START_FULLSCREEN
    override val stopAction: String = FloatingBallService.ACTION_STOP_FULLSCREEN
}
