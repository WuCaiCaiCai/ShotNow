package com.shotnow.overlay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import com.shotnow.R

/**
 * Full-screen preview overlay with a floating bottom icon bar for editing
 * a fullscreen screenshot before saving (Delete, Crop, Copy, Save).
 */
class FullscreenEditorOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
) {
    private var root: FrameLayout? = null
    private var showing = false

    fun show(
        bitmap: Bitmap,
        accentColor: Int,
        onAccentColor: Int,
        onSave: (Rect?) -> Unit,
        onCopy: (Rect?) -> Unit,
        onDelete: () -> Unit,
    ) {
        if (showing) dismiss()

        val density = context.resources.displayMetrics.density
        fun dp(value: Float): Int = (value * density).toInt()
        fun dpF(value: Float): Float = value * density

        fun closeThen(action: () -> Unit) {
            dismiss()
            action()
        }

        val frame = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) closeThen(onDelete)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.argb(235, 18, 18, 18))
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val previewView = CropPreviewView(context).apply {
            setImage(bitmap)
            this.accentColor = accentColor
            setPadding(dp(20f), dp(44f), dp(20f), dp(112f))
        }
        frame.addView(
            previewView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        val bottomBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            elevation = dpF(12f)
            background = GradientDrawable().apply {
                setColor(Color.argb(242, 32, 32, 30))
                cornerRadius = dpF(999f)
                setStroke(dp(1f), Color.argb(42, 255, 255, 255))
            }
        }

        fun makeIconButton(
            iconRes: Int,
            description: String,
            bgColor: Int,
            iconTint: Int,
            onClick: () -> Unit,
        ): ImageButton {
            val btn = ImageButton(context).apply {
                setImageResource(iconRes)
                contentDescription = description
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                imageTintList = ColorStateList.valueOf(iconTint)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(bgColor)
                }
                setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
                setOnClickListener { onClick() }
            }
            return btn
        }

        val neutralBg = Color.argb(30, 255, 255, 255)
        val deleteBtn = makeIconButton(
            iconRes = R.drawable.ic_edit_delete,
            description = "删除截图",
            bgColor = Color.argb(34, 255, 92, 92),
            iconTint = Color.rgb(255, 118, 118),
        ) {
            closeThen(onDelete)
        }

        lateinit var cropBtn: ImageButton
        cropBtn = makeIconButton(
            iconRes = R.drawable.ic_edit_crop,
            description = "裁剪截图",
            bgColor = neutralBg,
            iconTint = Color.WHITE,
        ) {
            val next = !previewView.cropEnabled
            previewView.cropEnabled = next
            (cropBtn.background as? GradientDrawable)?.setColor(
                if (next) accentColor else neutralBg,
            )
            cropBtn.imageTintList = ColorStateList.valueOf(
                if (next) onAccentColor else Color.WHITE,
            )
        }

        val copyBtn = makeIconButton(
            iconRes = R.drawable.ic_edit_copy,
            description = "复制到剪贴板",
            bgColor = neutralBg,
            iconTint = Color.WHITE,
        ) {
            onCopy(previewView.getSelectedBitmapRect())
        }

        val saveBtn = makeIconButton(
            iconRes = R.drawable.ic_edit_save,
            description = "保存截图",
            bgColor = accentColor,
            iconTint = onAccentColor,
        ) {
            val cropRect = previewView.getSelectedBitmapRect()
            closeThen { onSave(cropRect) }
        }

        val btnSize = dp(48f)
        val gap = dp(12f)
        listOf(deleteBtn, cropBtn, copyBtn, saveBtn).forEachIndexed { index, btn ->
            val lp = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                if (index > 0) marginStart = gap
            }
            bottomBar.addView(btn, lp)
        }

        frame.addView(
            bottomBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = dp(34f)
            },
        )

        // Subtle shutter flash layer on open.
        val flashView = View(context).apply {
            setBackgroundColor(Color.WHITE)
            alpha = 0.7f
        }
        frame.addView(
            flashView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        windowManager.addView(frame, params)
        showing = true
        root = frame

        flashView.animate()
            .alpha(0f)
            .setDuration(180)
            .withEndAction { frame.removeView(flashView) }
            .start()

        bottomBar.translationY = dpF(36f)
        bottomBar.alpha = 0f
        bottomBar.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(220)
            .setInterpolator(DecelerateInterpolator())
            .start()

        frame.post { frame.requestFocus() }
    }

    fun dismiss() {
        val frame = root ?: return
        showing = false
        root = null
        runCatching { windowManager.removeViewImmediate(frame) }
    }
}
