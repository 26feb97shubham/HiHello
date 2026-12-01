package com.app.hihlo.ui.HomeNew.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.app.hihlo.R

/**
 * Instagram-style circular upload indicator drawn around the user's story avatar.
 * Progress is animated between updates and the completed ring gets a short scale pulse.
 */
class StoryUploadRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val strokeWidth = 3.2f * density
    private val bounds = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        this.strokeWidth = this@StoryUploadRingView.strokeWidth
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@StoryUploadRingView.strokeWidth
        color = 0x55333333
    }
    private val progressTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 12f * density
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT,
            android.graphics.Typeface.BOLD
        )
        setShadowLayer(2f * density, 0f, 1f * density, 0xCC000000.toInt())
    }
    private var currentProgress = 0f
    private var progressAnimator: ValueAnimator? = null
    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    fun setProgress(progress: Int) {
        val target = progress.coerceIn(0, 100).toFloat()
        progressAnimator?.cancel()
        progressAnimator = ValueAnimator.ofFloat(currentProgress, target).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                currentProgress = it.animatedValue as Float
                invalidate()
            }
            if (target >= 100f) {
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        playCompletionAnimation()
                    }
                })
            }
            start()
        }
    }

    private fun playCompletionAnimation() {
        animate().cancel()
        scaleX = 1f
        scaleY = 1f
        animate()
            .scaleX(1.12f)
            .scaleY(1.12f)
            .setDuration(160L)
            .withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
            }
            .start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = strokeWidth / 2f + 1f * density
        bounds.set(inset, inset, width - inset, height - inset)
        val cx = bounds.centerX()
        val cy = bounds.centerY()

        canvas.drawCircle(cx, cy, (bounds.width() - strokeWidth) / 2f, trackPaint)

        val shader = SweepGradient(
            cx,
            cy,
            intArrayOf(
                ContextCompat.getColor(context, R.color.theme),
                0xFFFFB45C.toInt(),
                ContextCompat.getColor(context, R.color.theme)
            ),
            floatArrayOf(0f, 0.52f, 1f)
        )
        val matrix = android.graphics.Matrix().apply { setRotate(-90f, cx, cy) }
        shader.setLocalMatrix(matrix)
        paint.shader = shader
        canvas.drawArc(bounds, -90f, 360f * (currentProgress / 100f), false, paint)
        paint.shader = null

        // Keep the upload percentage centered over the avatar, inside the ring.
        val percentageText = "${currentProgress.toInt().coerceIn(0, 100)}%"
        val textBaseline = cy - (progressTextPaint.ascent() + progressTextPaint.descent()) / 2f
        canvas.drawText(percentageText, cx, textBaseline, progressTextPaint)
    }

    override fun onDetachedFromWindow() {
        progressAnimator?.cancel()
        animate().cancel()
        super.onDetachedFromWindow()
    }
}
