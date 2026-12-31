package com.shotnow.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.shotnow.MainActivity
import com.shotnow.R
import com.shotnow.capture.ScreenCaptureController
import com.shotnow.capture.ShotAccessibilityService
import com.shotnow.clipboard.ClipboardHelper
import com.shotnow.overlay.BallMode
import com.shotnow.overlay.FloatingBallView
import com.shotnow.overlay.FullscreenEditorOverlay
import com.shotnow.overlay.FullscreenFeedbackOverlay
import com.shotnow.overlay.SelectionOverlay
import com.shotnow.settings.AccessibilityRepair
import com.shotnow.settings.ShotPrefs
import com.shotnow.settings.ThemeColors
import com.shotnow.state.AppState
import com.shotnow.storage.ScreenshotSaver
import com.shotnow.tile.BaseBallTileService
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executors

class FloatingBallService : Service() {

    companion object {
        const val ACTION_START_REGION = "com.shotnow.action.START_REGION"
        const val ACTION_STOP_REGION = "com.shotnow.action.STOP_REGION"
        const val ACTION_START_FULLSCREEN = "com.shotnow.action.START_FULLSCREEN"
        const val ACTION_STOP_FULLSCREEN = "com.shotnow.action.STOP_FULLSCREEN"
        const val ACTION_STOP = "com.shotnow.action.STOP"
        const val ACTION_UPDATE_SIZE = "com.shotnow.action.UPDATE_SIZE"
        const val ACTION_UPDATE_APPEARANCE = "com.shotnow.action.UPDATE_APPEARANCE"

        private const val CHANNEL_ID = "shotnow_ball"
        private const val NOTIFICATION_ID = 1001
        private const val BALL_PREFS = "ball"
        private const val HIDE_SETTLE_DELAY_MS = 180L
    }

    private enum class State { IDLE, CAPTURING, SELECTING, PROCESSING }

    private class BallSlot(
        val mode: BallMode,
        val prefXKey: String,
        val prefYKey: String,
        var view: FloatingBallView? = null,
        var params: WindowManager.LayoutParams? = null,
    ) {
        val isActive: Boolean get() = view != null
    }

    private lateinit var windowManager: WindowManager
    private lateinit var mainHandler: Handler
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private val regionSlot = BallSlot(BallMode.REGION, "x", "y")
    private val fullscreenSlot = BallSlot(BallMode.FULLSCREEN, "full_x", "full_y")
    private val allSlots get() = listOf(regionSlot, fullscreenSlot)

    private var selectionOverlay: SelectionOverlay? = null
    private var fullscreenFeedbackOverlay: FullscreenFeedbackOverlay? = null
    private var fullscreenEditorOverlay: FullscreenEditorOverlay? = null
    private var captureController: ScreenCaptureController? = null
    private var state = State.IDLE
    private var pendingMode: BallMode = BallMode.REGION
    private var destroying = false

    private val configCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            if (state == State.SELECTING) {
                selectionOverlay?.dismiss()
                selectionOverlay = null
                fullscreenEditorOverlay?.dismiss()
                fullscreenEditorOverlay = null
                restoreIdle()
                toast("屏幕方向改变，已取消本次截图")
            } else if (state == State.PROCESSING && pendingMode == BallMode.FULLSCREEN) {
                fullscreenFeedbackOverlay?.dismiss()
                restoreIdle()
            } else {
                fullscreenFeedbackOverlay?.dismiss()
            }
            allSlots.forEach { clampBall(it) }
        }

        override fun onLowMemory() = Unit
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        mainHandler = Handler(Looper.getMainLooper())
        createChannel()
        application.registerComponentCallbacks(configCallbacks)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START_REGION -> {
                handleStartBall(regionSlot)
                return START_NOT_STICKY
            }

            ACTION_STOP_REGION -> {
                handleStopBall(regionSlot)
                return START_NOT_STICKY
            }

            ACTION_START_FULLSCREEN -> {
                handleStartBall(fullscreenSlot)
                return START_NOT_STICKY
            }

            ACTION_STOP_FULLSCREEN -> {
                handleStopBall(fullscreenSlot)
                return START_NOT_STICKY
            }

            ACTION_UPDATE_SIZE -> {
                if (hasAnyActiveBall()) updateBallsSize() else stopSelf()
                return START_NOT_STICKY
            }

            ACTION_UPDATE_APPEARANCE -> {
                if (hasAnyActiveBall()) updateBallsAppearance() else stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                if (!hasAnyActiveBall()) stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    private fun handleStartBall(slot: BallSlot) {
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) {
            toast("请先授予悬浮窗权限")
            if (!hasAnyActiveBall()) stopSelf()
            return
        }
        if (slot.isActive) {
            updateNotification()
            return
        }

        if (!ShotAccessibilityService.isConnected()) {
            val settingsReady = AccessibilityRepair.isReady(this)
            if (!settingsReady) {
                val canRepair = ShotPrefs.autoRepairEnabled(this) &&
                    AccessibilityRepair.hasWritePermission(this)
                if (!canRepair || !AccessibilityRepair.ensureEnabled(this)) {
                    toast("请先在设置中开启 ShotNow 截图服务")
                    if (!hasAnyActiveBall()) stopSelf()
                    return
                }
            }
        }

        if (captureController == null) {
            captureController = ScreenCaptureController()
        }
        if (!showBall(slot)) {
            if (!hasAnyActiveBall()) stopSelf()
            return
        }
        syncRunningState()
        updateNotification()
    }

    private fun handleStopBall(slot: BallSlot) {
        removeBall(slot)
        if (slot.mode == BallMode.REGION && state == State.SELECTING) {
            selectionOverlay?.dismiss()
            selectionOverlay = null
            restoreIdle()
        } else if (slot.mode == BallMode.FULLSCREEN && state == State.SELECTING) {
            fullscreenEditorOverlay?.dismiss()
            fullscreenEditorOverlay = null
            restoreIdle()
        }
        syncRunningState()
        if (!hasAnyActiveBall()) {
            stopSelf()
        } else {
            updateNotification()
        }
    }

    private fun hasAnyActiveBall(): Boolean = regionSlot.isActive || fullscreenSlot.isActive

    private fun syncRunningState() {
        AppState.setRegionBallRunning(regionSlot.isActive)
        AppState.setFullscreenBallRunning(fullscreenSlot.isActive)
        BaseBallTileService.requestAllTilesUpdate(this)
    }

    private fun startAsForeground() {
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingBallService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val (title, text) = when {
            regionSlot.isActive && fullscreenSlot.isActive ->
                "ShotNow 双悬浮球运行中" to "区域截图与全屏截图均已开启"

            fullscreenSlot.isActive ->
                "ShotNow 全屏截图悬浮球运行中" to "点悬浮球立即截取全屏并保存"

            else ->
                "ShotNow 区域截图悬浮球运行中" to "点悬浮球 → 拖出矩形 → 自动复制"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shot)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .addAction(0, "停止全部", stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "悬浮球",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持悬浮球运行"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun showBall(slot: BallSlot): Boolean {
        val visibleSize = dp(ShotPrefs.ballSize(this))
        val windowSize = visibleSize + dp(8)
        val bounds = screenMetrics()
        val prefs = getSharedPreferences(BALL_PREFS, MODE_PRIVATE)
        val maxX = (bounds.x - windowSize).coerceAtLeast(0)
        val maxY = (bounds.y - windowSize).coerceAtLeast(0)
        val defaultX = (bounds.x - windowSize - dp(16)).coerceIn(0, maxX)
        val baseY = (bounds.y / 3).coerceIn(0, maxY)
        val defaultY = if (slot.mode == BallMode.FULLSCREEN) {
            (baseY + windowSize + dp(18)).coerceIn(0, maxY)
        } else {
            baseY
        }

        val params = WindowManager.LayoutParams(
            windowSize,
            windowSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt(slot.prefXKey, defaultX).coerceIn(0, maxX)
            y = prefs.getInt(slot.prefYKey, defaultY).coerceIn(0, maxY)
        }

        val palette = ThemeColors.byId(ShotPrefs.themeId(this))
        val view = FloatingBallView(
            context = this,
            mode = slot.mode,
            params = params,
            boundsProvider = ::screenMetrics,
            onMoved = { x, y ->
                prefs.edit().putInt(slot.prefXKey, x).putInt(slot.prefYKey, y).apply()
            },
            accentColor = palette.accent,
            onAccentColor = palette.onAccent,
            opacityPercent = ShotPrefs.ballOpacity(this),
        )
        view.setOnClickListener { onBallTapped(slot.mode) }
        if (state != State.IDLE) {
            view.visibility = View.GONE
        }

        return try {
            windowManager.addView(view, params)
            slot.view = view
            slot.params = params
            true
        } catch (t: Throwable) {
            toast("无法显示悬浮球：${t.message}")
            false
        }
    }

    private fun removeBall(slot: BallSlot) {
        slot.view?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        slot.view = null
        slot.params = null
    }

    private fun onBallTapped(mode: BallMode) {
        if (state != State.IDLE) return
        pendingMode = mode
        state = State.CAPTURING

        if (ShotAccessibilityService.isConnected()) {
            beginCapture()
            return
        }

        val canRepair = ShotPrefs.autoRepairEnabled(this) &&
            AccessibilityRepair.hasWritePermission(this)
        if (!canRepair) {
            state = State.IDLE
            toast("无障碍服务已关闭，请重新开启")
            openAccessibilitySettings()
            return
        }

        toast("正在恢复无障碍服务…")
        if (AccessibilityRepair.isServiceRegistered(this)) {
            // Already registered but disconnected (e.g. crashed/killed on Android 14-16):
            // remove & re-add our component to clear crashed-service state and force rebind.
            rebindAccessibilityService(fallbackGlobalToggle = true)
        } else {
            AccessibilityRepair.ensureEnabled(this)
            waitForAccessibilityConnection(
                timeoutMs = 1200L,
                onConnected = { beginCapture() },
                onTimeout = { rebindAccessibilityService(fallbackGlobalToggle = true) },
            )
        }
    }

    private fun rebindAccessibilityService(fallbackGlobalToggle: Boolean) {
        if (destroying || state != State.CAPTURING) return
        if (ShotAccessibilityService.isConnected()) {
            beginCapture()
            return
        }

        AccessibilityRepair.removeService(this)
        mainHandler.postDelayed({
            if (destroying || state != State.CAPTURING) return@postDelayed
            AccessibilityRepair.ensureEnabled(this)
            waitForAccessibilityConnection(
                timeoutMs = 1500L,
                onConnected = { beginCapture() },
                onTimeout = {
                    if (fallbackGlobalToggle) {
                        fallbackGlobalAccessibilityToggle()
                    } else {
                        failAccessibilityRepair()
                    }
                },
            )
        }, 400)
    }

    private fun fallbackGlobalAccessibilityToggle() {
        if (destroying || state != State.CAPTURING) return
        if (ShotAccessibilityService.isConnected()) {
            beginCapture()
            return
        }

        AccessibilityRepair.removeService(this)
        AccessibilityRepair.setGlobalEnabled(this, false)
        mainHandler.postDelayed({
            if (destroying || state != State.CAPTURING) return@postDelayed
            AccessibilityRepair.ensureEnabled(this)
            AccessibilityRepair.setGlobalEnabled(this, true)
            waitForAccessibilityConnection(
                timeoutMs = 1500L,
                onConnected = { beginCapture() },
                onTimeout = { failAccessibilityRepair() },
            )
        }, 400)
    }

    private fun waitForAccessibilityConnection(
        timeoutMs: Long,
        onConnected: () -> Unit,
        onTimeout: () -> Unit,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        val poll = object : Runnable {
            override fun run() {
                if (destroying || state != State.CAPTURING) return
                if (ShotAccessibilityService.isConnected()) {
                    onConnected()
                    return
                }
                if (System.currentTimeMillis() >= deadline) {
                    onTimeout()
                    return
                }
                mainHandler.postDelayed(this, 100)
            }
        }
        mainHandler.postDelayed(poll, 100)
    }

    private fun failAccessibilityRepair() {
        if (destroying || state != State.CAPTURING) return
        state = State.IDLE
        toast("自动恢复失败，请手动开启无障碍")
        openAccessibilitySettings()
    }

    private fun beginCapture() {
        val controller = captureController
        if (controller == null) {
            state = State.IDLE
            toast("截图服务未就绪")
            return
        }

        // Dismiss any active overlays and hide ALL floating balls so none appear in the screenshot.
        fullscreenFeedbackOverlay?.dismiss()
        fullscreenEditorOverlay?.dismiss()
        fullscreenEditorOverlay = null
        setAllBallsVisible(false)

        mainHandler.postDelayed({
            if (destroying || state != State.CAPTURING) return@postDelayed
            controller.capture { result ->
                val bitmap = result.getOrNull()
                if (bitmap == null) {
                    restoreIdle()
                    toast(result.exceptionOrNull()?.message ?: "截图失败")
                } else {
                    when (pendingMode) {
                        BallMode.REGION -> showSelection(bitmap)
                        BallMode.FULLSCREEN -> handleFullscreenCapture(bitmap)
                    }
                }
            }
        }, HIDE_SETTLE_DELAY_MS)
    }

    private fun handleFullscreenCapture(bitmap: Bitmap) {
        if (ShotPrefs.fullscreenEditBeforeSave(this)) {
            showFullscreenEditor(bitmap)
            return
        }

        state = State.PROCESSING

        // Start feedback animation immediately on the main thread; restore floating balls right after flash.
        val feedback = fullscreenFeedbackOverlay ?: FullscreenFeedbackOverlay(this, windowManager).also {
            fullscreenFeedbackOverlay = it
        }
        feedback.show(
            bitmap = bitmap,
            onFlashFinished = {
                if (!destroying) {
                    restoreIdle()
                }
            },
        )

        // Save full-resolution PNG in background.
        saveFullscreenBitmap(bitmap, cropRect = null, restoreOnComplete = false)
    }

    private fun showFullscreenEditor(bitmap: Bitmap) {
        state = State.SELECTING
        val palette = ThemeColors.byId(ShotPrefs.themeId(this))
        val editor = FullscreenEditorOverlay(this, windowManager)
        fullscreenEditorOverlay = editor
        try {
            editor.show(
                bitmap = bitmap,
                accentColor = palette.accent,
                onAccentColor = palette.onAccent,
                onSave = { cropRect ->
                    fullscreenEditorOverlay = null
                    state = State.PROCESSING
                    saveFullscreenBitmap(bitmap, cropRect = cropRect, restoreOnComplete = true)
                },
                onCopy = { cropRect ->
                    copyFullscreenToClipboard(bitmap, cropRect)
                },
                onDelete = {
                    fullscreenEditorOverlay = null
                    toast("已删除截图")
                    restoreIdle()
                },
            )
        } catch (t: Throwable) {
            fullscreenEditorOverlay = null
            restoreIdle()
            toast("无法打开编辑栏：${t.message}")
        }
    }

    private fun saveFullscreenBitmap(
        source: Bitmap,
        cropRect: Rect?,
        restoreOnComplete: Boolean,
    ) {
        val customDirUri = ShotPrefs.saveDirUri(this)
        ioExecutor.execute {
            val target = if (cropRect != null) {
                runCatching {
                    Bitmap.createBitmap(
                        source,
                        cropRect.left,
                        cropRect.top,
                        cropRect.width(),
                        cropRect.height(),
                    )
                }.getOrNull()
            } else {
                source
            }

            if (target == null) {
                mainHandler.post {
                    if (destroying) return@post
                    toast("裁剪失败")
                    if (restoreOnComplete) restoreIdle()
                }
                return@execute
            }

            val saveResult = ScreenshotSaver.saveFullscreen(this, target, customDirUri)
            mainHandler.post {
                if (destroying) return@post
                if (saveResult.success) {
                    toast("已保存到 ${saveResult.displayLocation}")
                } else {
                    toast(saveResult.errorMessage ?: "保存截图失败")
                }
                if (restoreOnComplete) restoreIdle()
            }
        }
    }

    private fun copyFullscreenToClipboard(source: Bitmap, cropRect: Rect?) {
        ioExecutor.execute {
            val target = if (cropRect != null) {
                runCatching {
                    Bitmap.createBitmap(
                        source,
                        cropRect.left,
                        cropRect.top,
                        cropRect.width(),
                        cropRect.height(),
                    )
                }.getOrNull()
            } else {
                source
            }

            if (target == null) {
                mainHandler.post {
                    if (!destroying) toast("裁剪失败")
                }
                return@execute
            }

            val directory = File(cacheDir, "shots").apply { mkdirs() }
            val name = UUID.randomUUID().toString().replace("-", "")
            val file = File(directory, "$name.png")
            val saved = try {
                FileOutputStream(file).use { output ->
                    target.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            } catch (t: Throwable) {
                false
            }
            cleanupShots(directory, file)
            mainHandler.post {
                if (destroying) return@post
                if (saved) {
                    val copied = ClipboardHelper.copyImage(this, file)
                    toast(if (copied) "已复制 ${target.width} × ${target.height}" else "写入剪贴板失败")
                } else {
                    toast("复制截图失败")
                }
            }
        }
    }

    private fun showSelection(bitmap: Bitmap) {
        state = State.SELECTING
        val overlay = SelectionOverlay(this, windowManager)
        selectionOverlay = overlay
        try {
            overlay.show(
                bitmap = bitmap,
                stylusOnly = ShotPrefs.sPenOnly(this),
                accentColor = ThemeColors.byId(ShotPrefs.themeId(this)).accent,
                onSelected = { rect ->
                    selectionOverlay = null
                    copyRegion(bitmap, rect)
                },
                onCancel = {
                    selectionOverlay = null
                    restoreIdle()
                },
                onRejected = {
                    toast("选区太小，请重新拖动")
                },
            )
        } catch (t: Throwable) {
            selectionOverlay = null
            restoreIdle()
            toast("无法显示选区：${t.message}")
        }
    }

    private fun copyRegion(source: Bitmap, rect: Rect) {
        if (rect.width() < 1 || rect.height() < 1) {
            restoreIdle()
            return
        }
        state = State.PROCESSING
        val width = rect.width()
        val height = rect.height()

        ioExecutor.execute {
            val crop = try {
                Bitmap.createBitmap(source, rect.left, rect.top, width, height)
            } catch (t: Throwable) {
                null
            }
            if (crop == null) {
                mainHandler.post {
                    if (destroying) return@post
                    restoreIdle()
                    toast("裁剪失败")
                }
                return@execute
            }

            val directory = File(cacheDir, "shots").apply { mkdirs() }
            val name = UUID.randomUUID().toString().replace("-", "")
            val file = File(directory, "$name.png")
            val saved = try {
                FileOutputStream(file).use { output ->
                    crop.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            } catch (t: Throwable) {
                false
            }
            cleanupShots(directory, file)
            mainHandler.post {
                if (destroying) return@post
                if (saved) {
                    val copied = ClipboardHelper.copyImage(this, file)
                    toast(if (copied) "已复制 $width × $height" else "写入剪贴板失败")
                } else {
                    toast("保存截图失败")
                }
                restoreIdle()
            }
        }
    }

    private fun cleanupShots(directory: File, keep: File) {
        val now = System.currentTimeMillis()
        directory.listFiles()?.forEach { file ->
            if (file != keep && now - file.lastModified() > 60 * 60 * 1000L) {
                runCatching { file.delete() }
            }
        }
    }

    private fun setAllBallsVisible(visible: Boolean) {
        val target = if (visible) View.VISIBLE else View.GONE
        allSlots.forEach { slot ->
            slot.view?.let { view ->
                if (!visible) {
                    view.animate().cancel()
                    view.scaleX = 1f
                    view.scaleY = 1f
                }
                view.visibility = target
            }
        }
    }

    private fun restoreIdle() {
        if (destroying) return
        state = State.IDLE
        setAllBallsVisible(true)
    }

    private fun updateBallsSize() {
        val newSize = dp(ShotPrefs.ballSize(this)) + dp(8)
        allSlots.forEach { slot ->
            val view = slot.view ?: return@forEach
            val params = slot.params ?: return@forEach
            if (params.width == newSize) return@forEach
            val delta = (newSize - params.width) / 2
            params.width = newSize
            params.height = newSize
            params.x -= delta
            params.y -= delta
            runCatching { windowManager.updateViewLayout(view, params) }
            clampBall(slot)
            saveBallPosition(slot)
        }
    }

    private fun updateBallsAppearance() {
        val palette = ThemeColors.byId(ShotPrefs.themeId(this))
        val opacity = ShotPrefs.ballOpacity(this)
        allSlots.forEach { slot ->
            slot.view?.applyAppearance(
                accent = palette.accent,
                onAccent = palette.onAccent,
                opacity = opacity,
            )
        }
    }

    private fun clampBall(slot: BallSlot) {
        val view = slot.view ?: return
        val params = slot.params ?: return
        val bounds = screenMetrics()
        params.x = params.x.coerceIn(0, (bounds.x - params.width).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (bounds.y - params.height).coerceAtLeast(0))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun saveBallPosition(slot: BallSlot) {
        val params = slot.params ?: return
        getSharedPreferences(BALL_PREFS, MODE_PRIVATE)
            .edit()
            .putInt(slot.prefXKey, params.x)
            .putInt(slot.prefYKey, params.y)
            .apply()
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun screenMetrics(): Point {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            Point(bounds.width(), bounds.height())
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            Point(metrics.widthPixels, metrics.heightPixels)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        destroying = true
        runCatching { application.unregisterComponentCallbacks(configCallbacks) }
        selectionOverlay?.dismiss()
        selectionOverlay = null
        fullscreenFeedbackOverlay?.dismiss()
        fullscreenFeedbackOverlay = null
        fullscreenEditorOverlay?.dismiss()
        fullscreenEditorOverlay = null
        allSlots.forEach { removeBall(it) }
        captureController?.shutdown()
        captureController = null
        ioExecutor.shutdown()
        AppState.setRegionBallRunning(false)
        AppState.setFullscreenBallRunning(false)
        BaseBallTileService.requestAllTilesUpdate(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
