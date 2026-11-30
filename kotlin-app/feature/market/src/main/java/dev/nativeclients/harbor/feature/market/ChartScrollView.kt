package dev.nativeclients.harbor.feature.market

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ScrollView
import kotlin.math.abs

class ChartScrollView(context: Context, attrs: AttributeSet?) : ScrollView(context, attrs) {
    internal var chart: CandleChartView? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val chartLocation = IntArray(2)
    private val scrollLocation = IntArray(2)
    private var chartTouch = false
    private var multiTouch = false
    private var downX = 0f
    private var downY = 0f

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                chartTouch = startsOnChart()
                multiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (chartTouch) {
                multiTouch = true
                return false
            }
            MotionEvent.ACTION_MOVE -> if (chartTouch) {
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                // 父容器先收到 MOVE，横向占优时让图表先完成方向判定。
                if (multiTouch || dy <= touchSlop || dx > dy) return false
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    private fun startsOnChart(): Boolean {
        val target = chart ?: return false
        if (!target.isShown) return false
        target.getLocationInWindow(chartLocation)
        getLocationInWindow(scrollLocation)
        val x = downX - (chartLocation[0] - scrollLocation[0])
        val y = downY - (chartLocation[1] - scrollLocation[1])
        return x >= 0f && x < target.width && y >= 0f && y < target.height
    }
}
