package com.huatu.app

import android.content.Context
import android.graphics.PointF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import kotlin.math.max

/**
 * 可整体平移 / 双指缩放的容器。
 *
 * PhotoEditor 库本身只对单个标注对象做缩放，并不平移、缩放源图与覆盖层；
 * 本容器把 PhotoEditorView 作为子 View，用 ScaleGestureDetector + 拖动
 * 对整体做矩阵式平移与缩放，使源图与标注覆盖层同步移动。
 *
 * 手势避让：双指落在已选中的文字 / 贴纸 / 自研形状对象上时，容器不拦截，
 * 把双指缩放交给对象自身；只有空白区域的双指才由容器接管整图缩放。
 * 单指事件始终不拦截，留给库内绘制与对象拖动。
 */
class ZoomableContainer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    /** 返回屏幕坐标 (rawX, rawY) 是否命中某个可交互对象；命中则容器放弃拦截 */
    var objectHitTest: ((rawX: Int, rawY: Int) -> Boolean)? = null

    private val scaleDetector = ScaleGestureDetector(context, object :
        ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            scale = (scale * detector.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
            applyTransform()
            return true
        }
    })

    private var scale = 1f
    private var transX = 0f
    private var transY = 0f
    private var lastFocus = PointF()
    private var panning = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.pointerCount < 2) return false
        if (objectHitTest?.invoke(ev.rawX.toInt(), ev.rawY.toInt()) == true) return false
        return true
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastFocus.set(ev.x, ev.y)
                panning = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                lastFocus.set(ev.x, ev.y)
                panning = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (panning) {
                    val dx = ev.x - lastFocus.x
                    val dy = ev.y - lastFocus.y
                    lastFocus.set(ev.x, ev.y)
                    transX += dx
                    transY += dy
                    clampTranslation()
                    applyTransform()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> panning = false
        }
        return true
    }

    private fun clampTranslation() {
        val child = getChildAt(0) ?: return
        val maxX = max(0f, child.width * scale - width) / 2f + width * 0.1f
        val maxY = max(0f, child.height * scale - height) / 2f + height * 0.1f
        transX = transX.coerceIn(-maxX, maxX)
        transY = transY.coerceIn(-maxY, maxY)
    }

    private fun applyTransform() {
        val child = getChildAt(0) ?: return
        child.pivotX = width / 2f
        child.pivotY = height / 2f
        child.scaleX = scale
        child.scaleY = scale
        child.translationX = transX
        child.translationY = transY
    }

    /** 复位整体平移与缩放。 */
    fun resetZoom() {
        scale = 1f
        transX = 0f
        transY = 0f
        applyTransform()
    }

    companion object {
        private const val MIN_SCALE = 1f
        private const val MAX_SCALE = 5f
    }
}
