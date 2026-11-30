package dev.nativeclients.harbor.feature.market

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import dev.nativeclients.harbor.core.design.changeColor
import dev.nativeclients.harbor.core.model.PriceColorScheme

class SparklineView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val line = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = resources.displayMetrics.density * 1.3f
    }
    private var series = emptyList<Float>()
    private var latest: Float? = null
    private var direction = 0
    private var scheme = PriceColorScheme.CN_RED_UP

    internal fun show(points: List<Float>, latest: Float?, direction: Int, scheme: PriceColorScheme) {
        if (series == points && this.latest == latest && this.direction == direction && this.scheme == scheme) return
        series = points
        this.latest = latest
        this.direction = direction
        this.scheme = scheme
        rebuildLine()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rebuildLine()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawPath(line, paint)
    }

    private fun rebuildLine() {
        paint.color = context.changeColor(direction, scheme)
        paint.alpha = 185
        line.rewind()
        if (series.size >= 2 && width > 0 && height > 0) {
            val lastIndex = series.lastIndex
            val lastValue = latest ?: series[lastIndex]
            var low = lastValue
            var high = lastValue
            for (index in 0 until lastIndex) {
                val value = series[index]
                low = minOf(low, value)
                high = maxOf(high, value)
            }
            val span = (high - low).coerceAtLeast(0.01f)
            for (index in 0..lastIndex) {
                val value = if (index == lastIndex) lastValue else series[index]
                val x = 1f + (width - 2f) * index / lastIndex
                val y = height * (0.70f - 0.4f * (value - low) / span)
                if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
        }
        postInvalidateOnAnimation()
    }
}
