package dev.nativeclients.harbor.feature.market

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.design.R as DesignR
import dev.nativeclients.harbor.core.model.PriceColorScheme

class SparklineView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val line = Path()
    private val baseline = Path()
    private val density = resources.displayMetrics.density
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(DesignR.color.divider)
        style = Paint.Style.STROKE
        strokeWidth = density
        pathEffect = DashPathEffect(floatArrayOf(2f * density, 2f * density), 0f)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = density * 1.6f
    }
    private var series = emptyList<Float>()
    private var latest: Float? = null
    private var previousClose: Float? = null
    private var direction = 0
    private var scheme = PriceColorScheme.CN_RED_UP

    internal fun show(points: List<Float>, latest: Float?, previousClose: Float?, direction: Int, scheme: PriceColorScheme) {
        if (series == points && this.latest == latest && this.previousClose == previousClose &&
            this.direction == direction && this.scheme == scheme
        ) return
        series = points
        this.latest = latest
        this.previousClose = previousClose
        this.direction = direction
        this.scheme = scheme
        rebuildLine()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rebuildLine()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawPath(baseline, guide)
        canvas.drawPath(line, paint)
    }

    private fun rebuildLine() {
        paint.color = context.changeColor(direction, scheme)
        line.rewind()
        baseline.rewind()
        if (series.size >= 2 && width > 0 && height > 0) {
            val lastIndex = series.lastIndex
            val lastValue = latest ?: series[lastIndex]
            val reference = previousClose ?: lastValue
            var low = minOf(lastValue, reference)
            var high = maxOf(lastValue, reference)
            for (index in 0 until lastIndex) {
                val value = series[index]
                low = minOf(low, value)
                high = maxOf(high, value)
            }
            val span = (high - low).coerceAtLeast(0.01f)
            val bottom = height * (22f / 26f)
            val plotHeight = height * (18f / 26f)
            if (previousClose != null) {
                val y = bottom - plotHeight * (reference - low) / span
                baseline.moveTo(0f, y)
                baseline.lineTo(width.toFloat(), y)
            }
            for (index in 0..lastIndex) {
                val value = if (index == lastIndex) lastValue else series[index]
                val x = 1f + (width - 2f) * index / lastIndex
                val y = bottom - plotHeight * (value - low) / span
                if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
        }
        postInvalidateOnAnimation()
    }
}
