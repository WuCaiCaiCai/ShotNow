package com.shotnow.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Displays a captured fullscreen screenshot with an optional interactive crop frame.
 * Supports dragging corners, edges, or moving the entire crop region.
 */
class CropPreviewView(context: Context) : View(context) {

    private enum class Handle {
        NONE,
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
        LEFT,
        RIGHT,
        TOP,
        BOTTOM,
        MOVE,
    }

    private val density = resources.displayMetrics.density
    private val hitRadius = dp(28f)
    private val minCropPx = dp(48f)

    private var bitmap: Bitmap? = null
    private val imageRect = RectF()
    private val cropRect = RectF()
    private val clipPath = Path()
    private val badgeRect = RectF()

    var cropEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value && !imageRect.isEmpty) {
                cropRect.set(imageRect)
            }
            activeHandle = Handle.NONE
            invalidate()
        }

    var accentColor: Int = 0xFFE97845.toInt()
        set(value) {
            field = value
            handlePaint.color = value
            invalidate()
        }

    private var activeHandle = Handle.NONE
    private var lastX = 0f
    private var lastY = 0f

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dimPaint = Paint().apply {
        color = Color.argb(150, 0, 0, 0)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dp(0.8f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.STROKE
        strokeWidth = dp(3.5f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 24, 24, 24)
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(12f)
        textAlign = Paint.Align.CENTER
    }

    fun setImage(bmp: Bitmap) {
        bitmap = bmp
        computeImageRect()
        invalidate()
    }

    /**
     * Returns the selected region in bitmap pixel coordinates if crop mode is active,
     * or null when the full original bitmap should be used.
     */
    fun getSelectedBitmapRect(): Rect? {
        val bmp = bitmap ?: return null
        if (!cropEnabled || imageRect.isEmpty || cropRect.isEmpty) return null

        val scaleX = bmp.width / imageRect.width()
        val scaleY = bmp.height / imageRect.height()

        val left = ((cropRect.left - imageRect.left) * scaleX).roundToInt().coerceIn(0, bmp.width - 1)
        val top = ((cropRect.top - imageRect.top) * scaleY).roundToInt().coerceIn(0, bmp.height - 1)
        val right = ((cropRect.right - imageRect.left) * scaleX).roundToInt().coerceIn(left + 1, bmp.width)
        val bottom = ((cropRect.bottom - imageRect.top) * scaleY).roundToInt().coerceIn(top + 1, bmp.height)

        return if (left == 0 && top == 0 && right == bmp.width && bottom == bmp.height) {
            null
        } else {
            Rect(left, top, right, bottom)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeImageRect()
    }

    private fun computeImageRect() {
        val bmp = bitmap ?: return
        val availW = (width - paddingLeft - paddingRight).toFloat()
        val availH = (height - paddingTop - paddingBottom).toFloat()
        if (availW <= 0f || availH <= 0f) return

        val scale = min(availW / bmp.width, availH / bmp.height)
        val drawnW = bmp.width * scale
        val drawnH = bmp.height * scale
        val left = paddingLeft + (availW - drawnW) / 2f
        val top = paddingTop + (availH - drawnH) / 2f

        imageRect.set(left, top, left + drawnW, top + drawnH)
        cropRect.set(imageRect)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (imageRect.isEmpty) computeImageRect()
        if (imageRect.isEmpty) return

        if (!cropEnabled) {
            val radius = dp(10f)
            clipPath.reset()
            clipPath.addRoundRect(imageRect, radius, radius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(bmp, null, imageRect, bitmapPaint)
            canvas.restore()
            return
        }

        // Draw full image, then dim outside cropRect.
        canvas.drawBitmap(bmp, null, imageRect, bitmapPaint)

        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, cropRect.top, dimPaint)
        canvas.drawRect(imageRect.left, cropRect.bottom, imageRect.right, imageRect.bottom, dimPaint)
        canvas.drawRect(imageRect.left, cropRect.top, cropRect.left, cropRect.bottom, dimPaint)
        canvas.drawRect(cropRect.right, cropRect.top, imageRect.right, cropRect.bottom, dimPaint)

        // Rule-of-thirds grid inside cropRect.
        val thirdW = cropRect.width() / 3f
        val thirdH = cropRect.height() / 3f
        canvas.drawLine(cropRect.left + thirdW, cropRect.top, cropRect.left + thirdW, cropRect.bottom, gridPaint)
        canvas.drawLine(cropRect.left + thirdW * 2f, cropRect.top, cropRect.left + thirdW * 2f, cropRect.bottom, gridPaint)
        canvas.drawLine(cropRect.left, cropRect.top + thirdH, cropRect.right, cropRect.top + thirdH, gridPaint)
        canvas.drawLine(cropRect.left, cropRect.top + thirdH * 2f, cropRect.right, cropRect.top + thirdH * 2f, gridPaint)

        // Crisp border & accent corner brackets.
        canvas.drawRect(cropRect, borderPaint)
        drawCornerHandles(canvas)
        drawSizeBadge(canvas, bmp)
    }

    private fun drawCornerHandles(canvas: Canvas) {
        val arm = min(dp(20f), min(cropRect.width(), cropRect.height()) * 0.35f)
        val l = cropRect.left
        val t = cropRect.top
        val r = cropRect.right
        val b = cropRect.bottom

        val path = Path().apply {
            moveTo(l, t + arm)
            lineTo(l, t)
            lineTo(l + arm, t)

            moveTo(r - arm, t)
            lineTo(r, t)
            lineTo(r, t + arm)

            moveTo(r, b - arm)
            lineTo(r, b)
            lineTo(r - arm, b)

            moveTo(l + arm, b)
            lineTo(l, b)
            lineTo(l, b - arm)
        }
        canvas.drawPath(path, handlePaint)
    }

    private fun drawSizeBadge(canvas: Canvas, bmp: Bitmap) {
        val rect = getSelectedBitmapRect()
        val pxW = rect?.width() ?: bmp.width
        val pxH = rect?.height() ?: bmp.height
        val label = "$pxW × $pxH"
        val textW = badgeTextPaint.measureText(label)
        val padH = dp(10f)
        val padV = dp(5f)
        val badgeW = textW + padH * 2f
        val badgeH = badgeTextPaint.textSize + padV * 2f
        val cx = cropRect.centerX().coerceIn(
            imageRect.left + badgeW / 2f,
            imageRect.right - badgeW / 2f,
        )
        val cy = (cropRect.top - badgeH / 2f - dp(8f)).let { above ->
            if (above - badgeH / 2f >= dp(12f)) above else cropRect.top + badgeH / 2f + dp(8f)
        }
        badgeRect.set(cx - badgeW / 2f, cy - badgeH / 2f, cx + badgeW / 2f, cy + badgeH / 2f)
        canvas.drawRoundRect(badgeRect, dp(6f), dp(6f), badgeBgPaint)
        val baseline = cy - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        canvas.drawText(label, cx, baseline, badgeTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!cropEnabled || imageRect.isEmpty) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeHandle = detectHandle(event.x, event.y)
                lastX = event.x
                lastY = event.y
                return activeHandle != Handle.NONE
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeHandle == Handle.NONE) return false
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                applyDrag(dx, dy)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeHandle = Handle.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun detectHandle(x: Float, y: Float): Handle {
        if (hypot(x - cropRect.left, y - cropRect.top) <= hitRadius) return Handle.TOP_LEFT
        if (hypot(x - cropRect.right, y - cropRect.top) <= hitRadius) return Handle.TOP_RIGHT
        if (hypot(x - cropRect.left, y - cropRect.bottom) <= hitRadius) return Handle.BOTTOM_LEFT
        if (hypot(x - cropRect.right, y - cropRect.bottom) <= hitRadius) return Handle.BOTTOM_RIGHT

        val insideY = y in (cropRect.top - hitRadius)..(cropRect.bottom + hitRadius)
        val insideX = x in (cropRect.left - hitRadius)..(cropRect.right + hitRadius)
        if (insideY && abs(x - cropRect.left) <= hitRadius) return Handle.LEFT
        if (insideY && abs(x - cropRect.right) <= hitRadius) return Handle.RIGHT
        if (insideX && abs(y - cropRect.top) <= hitRadius) return Handle.TOP
        if (insideX && abs(y - cropRect.bottom) <= hitRadius) return Handle.BOTTOM

        if (cropRect.contains(x, y)) return Handle.MOVE
        return Handle.NONE
    }

    private fun applyDrag(dx: Float, dy: Float) {
        val minW = min(minCropPx, imageRect.width())
        val minH = min(minCropPx, imageRect.height())

        when (activeHandle) {
            Handle.TOP_LEFT -> {
                cropRect.left = (cropRect.left + dx).coerceIn(imageRect.left, cropRect.right - minW)
                cropRect.top = (cropRect.top + dy).coerceIn(imageRect.top, cropRect.bottom - minH)
            }

            Handle.TOP_RIGHT -> {
                cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minW, imageRect.right)
                cropRect.top = (cropRect.top + dy).coerceIn(imageRect.top, cropRect.bottom - minH)
            }

            Handle.BOTTOM_LEFT -> {
                cropRect.left = (cropRect.left + dx).coerceIn(imageRect.left, cropRect.right - minW)
                cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minH, imageRect.bottom)
            }

            Handle.BOTTOM_RIGHT -> {
                cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minW, imageRect.right)
                cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minH, imageRect.bottom)
            }

            Handle.LEFT -> {
                cropRect.left = (cropRect.left + dx).coerceIn(imageRect.left, cropRect.right - minW)
            }

            Handle.RIGHT -> {
                cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minW, imageRect.right)
            }

            Handle.TOP -> {
                cropRect.top = (cropRect.top + dy).coerceIn(imageRect.top, cropRect.bottom - minH)
            }

            Handle.BOTTOM -> {
                cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minH, imageRect.bottom)
            }

            Handle.MOVE -> {
                val clampedDx = dx.coerceIn(imageRect.left - cropRect.left, imageRect.right - cropRect.right)
                val clampedDy = dy.coerceIn(imageRect.top - cropRect.top, imageRect.bottom - cropRect.bottom)
                cropRect.offset(clampedDx, clampedDy)
            }

            Handle.NONE -> Unit
        }
    }

    private fun dp(value: Float): Float = value * density
}
