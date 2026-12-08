package com.huatu.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * 框选覆盖层：在马赛克 / 选区复制 / 裁剪工具激活时，由用户拖拽出一个矩形区域。
 *
 * 库本身不提供矩形选区手势，本覆盖层悬浮在 PhotoEditorView 之上，
 * 只在 [mode] 非 [Mode.NONE] 时消费触摸事件；选中区域以 View 坐标 RectF 回调给 Activity。
 */
class SelectionOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { NONE, MOSAIC, REGION_COPY, CROP }

    var mode: Mode = Mode.NONE
        set(value) {
            field = value
            if (value == Mode.NONE) {
                selection.setEmpty()
                invalidate()
            }
        }

    var onRegionSelected: ((RectF) -> Unit)? = null

    private val selection = RectF()
    private var startX = 0f
    private var startY = 0f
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

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (mode == Mode.NONE) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                selection.set(startX, startY, startX, startY)
                dragging = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return true
                selection.set(
                    minOf(startX, event.x),
                    minOf(startY, event.y),
                    maxOf(startX, event.x),
                    maxOf(startY, event.y)
                )
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                dragging = false
                if (selection.width() >= MIN_SIZE && selection.height() >= MIN_SIZE) {
                    onRegionSelected?.invoke(RectF(selection))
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
        // 选区外压暗（简易实现：整块半透明底 + 选区描边）
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shadePaint)
        canvas.drawRect(selection, borderPaint)
    }

    companion object {
        private const val MIN_SIZE = 12f
    }
}
