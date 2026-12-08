package com.huatu.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.RelativeLayout
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * 自研形状对象：矩形 / 椭圆 / 直线 / 箭头。
 *
 * 库的形状画在共享 DrawingView 栈上，无逐对象视图、不可点选与拖动；本视图作为
 * 独立 View 加入 [ja.burhanrashid52.photoeditor.PhotoEditorView] 内，因此会进入
 * 库的导出位图。支持点选高亮、单指拖动；删除由 Activity 从自研栈移除。
 *
 * 持有的可编辑属性：颜色 / 线宽 / 线型（实线 / 虚线）/ 换向（箭头头端）。
 * 坐标基准：起止点均为 PhotoEditorView 局部坐标；视图边界 = 几何包围盒 + 触点容差。
 */
class ShapeObjectView(
    context: Context,
    val type: Type,
    color: Int,
    stroke: Float,
    start: PointF,
    end: PointF,
    dashed: Boolean = false,
    reversed: Boolean = false
) : View(context) {

    enum class Type { RECT, OVAL, ARROW, LINE }

    var isSelectedShape = false
        set(value) {
            field = value
            invalidate()
        }

    /** 当前颜色（可在选项栏修改） */
    var shapeColor: Int = color
        set(value) {
            field = value
            geometryPaint.color = value
            invalidate()
        }

    /** 当前线宽 px */
    var lineWidth: Float = stroke
        set(value) {
            field = value
            geometryPaint.strokeWidth = value
            invalidate()
        }

    /** 实线 / 虚线 */
    var dashed: Boolean = dashed
        set(value) {
            field = value
            applyDash()
            invalidate()
        }

    /** 箭头换向：true 时箭头头在起点（按压点），false 时在终点（抬手点） */
    var reversed: Boolean = reversed

    var onTap: (() -> Unit)? = null

    private val baseStart = PointF(start)
    private val baseEnd = PointF(end)
    private val pad = dp(20)

    private var downRawX = 0f
    private var downRawY = 0f
    private var downTx = 0f
    private var downTy = 0f
    private var moved = false

    private val geometryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val borderPaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }

    init {
        geometryPaint.color = color
        geometryPaint.strokeWidth = stroke
        applyDash()
        val bounds = computeBounds()
        layoutParams = RelativeLayout.LayoutParams(
            bounds.width().toInt().coerceAtLeast(1),
            bounds.height().toInt().coerceAtLeast(1)
        ).apply {
            leftMargin = bounds.left.toInt()
            topMargin = bounds.top.toInt()
        }
    }

    private fun applyDash() {
        geometryPaint.pathEffect = if (dashed) {
            DashPathEffect(floatArrayOf(18f, 12f), 0f)
        } else {
            null
        }
    }

    /** 选项栏批量改属性（颜色 / 线宽 / 线型 / 换向），并刷新绘制 */
    fun applyStyle(color: Int, stroke: Float, dashed: Boolean, reversed: Boolean) {
        this.shapeColor = color
        this.lineWidth = stroke
        this.dashed = dashed
        this.reversed = reversed
        invalidate()
    }

    private fun computeBounds(): RectF {
        val l = minOf(baseStart.x, baseEnd.x) - pad
        val t = minOf(baseStart.y, baseEnd.y) - pad
        val r = maxOf(baseStart.x, baseEnd.x) + pad
        val b = maxOf(baseStart.y, baseEnd.y) + pad
        return RectF(l, t, r, b)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                downTx = translationX
                downTy = translationY
                moved = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (abs(dx) + abs(dy) > TOUCH_SLOP) moved = true
                translationX = downTx + dx
                translationY = downTy + dy
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!moved) onTap?.invoke()
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = left.toFloat()
        val top = top.toFloat()
        val sx = baseStart.x - left
        val sy = baseStart.y - top
        val ex = baseEnd.x - left
        val ey = baseEnd.y - top

        when (type) {
            Type.RECT -> canvas.drawRect(RectF(sx, sy, ex, ey), geometryPaint)
            Type.OVAL -> canvas.drawOval(RectF(sx, sy, ex, ey), geometryPaint)
            Type.LINE -> canvas.drawLine(sx, sy, ex, ey, geometryPaint)
            Type.ARROW -> {
                canvas.drawLine(sx, sy, ex, ey, geometryPaint)
                // 换向决定箭头头落在哪一端
                val headX = if (reversed) sx else ex
                val headY = if (reversed) sy else ey
                val tailX = if (reversed) ex else sx
                val tailY = if (reversed) ey else sy
                drawArrowHead(canvas, tailX, tailY, headX, headY)
            }
        }

        if (isSelectedShape) {
            canvas.drawRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), borderPaint)
        }
    }

    private fun drawArrowHead(canvas: Canvas, sx: Float, sy: Float, ex: Float, ey: Float) {
        val len = hypot(ex - sx, ey - sy)
        val headLen = min(HEAD_MAX, len * 0.25f + HEAD_MIN)
        val angle = atan2(ey - sy, ex - sx)
        val a1 = angle - ANGLE_OPENING
        val a2 = angle + ANGLE_OPENING
        val hx1 = ex - headLen * cos(a1)
        val hy1 = ey - headLen * sin(a1)
        val hx2 = ex - headLen * cos(a2)
        val hy2 = ey - headLen * sin(a2)
        canvas.drawLine(ex, ey, hx1, hy1, geometryPaint)
        canvas.drawLine(ex, ey, hx2, hy2, geometryPaint)
    }

    private fun dp(v: Int): Float = v * resources.displayMetrics.density

    companion object {
        private const val TOUCH_SLOP = 8f
        private const val HEAD_MAX = 40f
        private const val HEAD_MIN = 14f
        private const val ANGLE_OPENING = Math.PI.toFloat() / 7f
    }
}
