package com.huatu.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * 框选 / 形状绘制覆盖层，悬浮在 PhotoEditorView 之上。
 *
 * - MOSAIC / REGION_COPY / CROP：拖拽出矩形区域，回调 RectF。
 * - SHAPE：拖拽定义直线 / 矩形 / 椭圆 / 箭头的起止点；按压落下点为起点，抬手离开点
 *   为终点，回调两个原始 PointF（方向不被归一化翻转）；抬手后由 Activity 生成
 *   [ShapeObjectView]。
 *
 * 库本身不提供矩形选区手势与可编辑形状对象，本覆盖层只在对应模式下消费触摸事件。
 */
class SelectionOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { NONE, MOSAIC, REGION_COPY, CROP, SHAPE }

    var mode: Mode = Mode.NONE
        set(value) {
            field = value
            if (value == Mode.NONE) {
                selection.setEmpty()
                invalidate()
            }
        }

    /** SHAPE 模式下预览的形状类型 */
    var previewType: ShapeObjectView.Type = ShapeObjectView.Type.LINE

    var onRegionSelected: ((RectF) -> Unit)? = null
    var onShapeDrawn: ((PointF, PointF) -> Unit)? = null

    private val selection = RectF()
    private var rawStartX = 0f
    private var rawStartY = 0f
    private var rawEndX = 0f
    private var rawEndY = 0f
    private var dragging = false

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55000000
        style = Paint.Style.FILL
    }
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF212121.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (mode == Mode.NONE) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                rawStartX = event.x
                rawStartY = event.y
                rawEndX = event.x
                rawEndY = event.y
                selection.set(rawStartX, rawStartY, rawStartX, rawStartY)
                dragging = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return true
                rawEndX = event.x
                rawEndY = event.y
                selection.set(
                    minOf(rawStartX, rawEndX),
                    minOf(rawStartY, rawEndY),
                    maxOf(rawStartX, rawEndX),
                    maxOf(rawStartY, rawEndY)
                )
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                dragging = false
                when (mode) {
                    Mode.SHAPE -> {
                        val len = hypot(rawEndX - rawStartX, rawEndY - rawStartY)
                        if (len >= MIN_SIZE) {
                            onShapeDrawn?.invoke(PointF(rawStartX, rawStartY), PointF(rawEndX, rawEndY))
                        }
                    }
                    else -> {
                        if (selection.width() >= MIN_SIZE && selection.height() >= MIN_SIZE) {
                            onRegionSelected?.invoke(RectF(selection))
                        }
                    }
                }
                selection.setEmpty()
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                selection.setEmpty()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (mode == Mode.NONE || selection.isEmpty) return
        when (mode) {
            Mode.SHAPE -> drawPreview(canvas)
            else -> {
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shadePaint)
                canvas.drawRect(selection, borderPaint)
            }
        }
    }

    private fun drawPreview(canvas: Canvas) {
        when (previewType) {
            ShapeObjectView.Type.RECT -> canvas.drawRect(selection, previewPaint)
            ShapeObjectView.Type.OVAL -> canvas.drawOval(selection, previewPaint)
            ShapeObjectView.Type.LINE ->
                canvas.drawLine(rawStartX, rawStartY, rawEndX, rawEndY, previewPaint)
            ShapeObjectView.Type.ARROW -> {
                canvas.drawLine(rawStartX, rawStartY, rawEndX, rawEndY, previewPaint)
                drawArrowHead(canvas, rawStartX, rawStartY, rawEndX, rawEndY)
            }
        }
    }

    private fun drawArrowHead(canvas: Canvas, sx: Float, sy: Float, ex: Float, ey: Float) {
        val len = hypot(ex - sx, ey - sy)
        if (len < 1f) return
        val headLen = min(40f, len * 0.25f + 14f)
        val angle = atan2(ey - sy, ex - sx)
        val a1 = angle - Math.PI.toFloat() / 7f
        val a2 = angle + Math.PI.toFloat() / 7f
        canvas.drawLine(ex, ey, ex - headLen * cos(a1), ey - headLen * sin(a1), previewPaint)
        canvas.drawLine(ex, ey, ex - headLen * cos(a2), ey - headLen * sin(a2), previewPaint)
    }

    companion object {
        private const val MIN_SIZE = 12f
    }
}
