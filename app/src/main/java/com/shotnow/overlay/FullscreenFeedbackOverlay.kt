package com.shotnow.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Non-interactive full-screen feedback overlay for fullscreen screenshots:
 * 1. Brief white shutter flash across the screen.
 * 2. Smooth shrink of the captured screenshot into a rounded corner thumbnail card.
 * 3. Brief hold, then smooth slide & fade out.
 *
 * Uses FLAG_NOT_TOUCHABLE so the user can keep interacting with the screen immediately.
 */
class FullscreenFeedbackOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
    private var runningAnimators: AnimatorSet? = null
    private var pendingDismissRunnable: Runnable? = null

    fun show(
        bitmap: Bitmap,
        onFlashFinished: () -> Unit,
    ) {
        dismiss()

        val density = context.resources.displayMetrics.density
        fun dp(value: Float): Int = (value * density).toInt()
        fun dpF(value: Float): Float = value * density

        val container = FrameLayout(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }

        // Preview card: starts full screen and shrinks to bottom-start corner.
        val cornerRadius = dpF(12f)
        val borderWidth = dp(2.5f)
        val previewCard = FrameLayout(context).apply {
            alpha = 0f
            elevation = dpF(10f)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                setCornerRadius(cornerRadius)
            }
            setPadding(borderWidth, borderWidth, borderWidth, borderWidth)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadius)
                }
            }
            clipToOutline = true
        }

        val imageView = ImageView(context).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.CENTER_CROP
            val innerRadius = (cornerRadius - borderWidth).coerceAtLeast(dpF(4f))
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, innerRadius)
                }
            }
            clipToOutline = true
        }
        previewCard.addView(
            imageView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        container.addView(
            previewCard,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        // Full-screen white shutter flash layer on top of preview card.
        val flashView = View(context).apply {
            setBackgroundColor(Color.WHITE)
            alpha = 0f
        }
        container.addView(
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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val added = runCatching { windowManager.addView(container, params) }.isSuccess
        if (!added) {
            onFlashFinished()
            return
        }
        root = container

        container.post {
            if (root !== container) return@post
            val screenW = container.width.takeIf { it > 0 } ?: bitmap.width
            val screenH = container.height.takeIf { it > 0 } ?: bitmap.height

            val targetScale = 0.27f
            val marginStart = dpF(18f)
            val marginBottom = dpF(36f)
            val targetTx = marginStart - screenW * (1f - targetScale) / 2f
            val targetTy = screenH * (1f - targetScale) / 2f - marginBottom

            previewCard.pivotX = screenW / 2f
            previewCard.pivotY = screenH / 2f

            // Phase 1: Shutter flash in (70ms)
            val flashIn = ObjectAnimator.ofFloat(flashView, View.ALPHA, 0f, 0.85f).apply {
                duration = 70
            }

            // Phase 2: Flash out (180ms) while preview card appears & shrinks to corner (280ms)
            val flashOut = ObjectAnimator.ofFloat(flashView, View.ALPHA, 0.85f, 0f).apply {
                duration = 180
                interpolator = DecelerateInterpolator()
            }
            val cardAppear = ObjectAnimator.ofFloat(previewCard, View.ALPHA, 0f, 1f).apply {
                duration = 40
            }
            val shrinkX = ObjectAnimator.ofFloat(previewCard, View.SCALE_X, 1f, targetScale).apply {
                duration = 280
                interpolator = DecelerateInterpolator(1.6f)
            }
            val shrinkY = ObjectAnimator.ofFloat(previewCard, View.SCALE_Y, 1f, targetScale).apply {
                duration = 280
                interpolator = DecelerateInterpolator(1.6f)
            }
            val moveX = ObjectAnimator.ofFloat(previewCard, View.TRANSLATION_X, 0f, targetTx).apply {
                duration = 280
                interpolator = DecelerateInterpolator(1.6f)
            }
            val moveY = ObjectAnimator.ofFloat(previewCard, View.TRANSLATION_Y, 0f, targetTy).apply {
                duration = 280
                interpolator = DecelerateInterpolator(1.6f)
            }

            val shrinkGroup = AnimatorSet().apply {
                playTogether(flashOut, cardAppear, shrinkX, shrinkY, moveX, moveY)
            }

            val fullSet = AnimatorSet().apply {
                playSequentially(flashIn, shrinkGroup)
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false

                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (cancelled || root !== container) return
                        onFlashFinished()
                        scheduleFadeOut(container, previewCard, targetTy + dpF(20f))
                    }
                })
            }
            runningAnimators = fullSet
            fullSet.start()
        }
    }

    private fun scheduleFadeOut(
        container: FrameLayout,
        previewCard: View,
        exitTy: Float,
    ) {
        val runnable = Runnable {
            if (root !== container) return@Runnable
            val fadeOut = ObjectAnimator.ofFloat(previewCard, View.ALPHA, 1f, 0f).apply {
                duration = 220
                interpolator = AccelerateInterpolator()
            }
            val slideOut = ObjectAnimator.ofFloat(
                previewCard,
                View.TRANSLATION_Y,
                previewCard.translationY,
                exitTy,
            ).apply {
                duration = 220
                interpolator = AccelerateInterpolator()
            }
            val exitSet = AnimatorSet().apply {
                playTogether(fadeOut, slideOut)
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (root === container) dismiss()
                    }
                })
            }
            runningAnimators = exitSet
            exitSet.start()
        }
        pendingDismissRunnable = runnable
        mainHandler.postDelayed(runnable, 750)
    }

    fun dismiss() {
        pendingDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingDismissRunnable = null
        runningAnimators?.cancel()
        runningAnimators = null
        val frame = root ?: return
        root = null
        runCatching { windowManager.removeViewImmediate(frame) }
    }
}
