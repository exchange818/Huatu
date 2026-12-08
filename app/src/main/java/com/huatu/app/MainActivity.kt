package com.huatu.app

import android.Manifest
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import ja.burhanrashid52.photoeditor.OnPhotoEditorListener
import ja.burhanrashid52.photoeditor.OnSaveBitmap
import ja.burhanrashid52.photoeditor.PhotoEditor
import ja.burhanrashid52.photoeditor.PhotoEditorView
import ja.burhanrashid52.photoeditor.Position
import ja.burhanrashid52.photoeditor.SaveSettings
import ja.burhanrashid52.photoeditor.TextStyleBuilder
import ja.burhanrashid52.photoeditor.ViewType
import ja.burhanrashid52.photoeditor.shape.ShapeBuilder
import ja.burhanrashid52.photoeditor.shape.ShapeType
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque

/**
 * 画图 v0.4：基于 PhotoEditor 3.1.1 的原生标注应用。
 *
 * 工具条（8 列网格，自动多行）：画笔 / 直线 / 矩形 / 圆形 / 箭头 / 文字 / 颜色 / 贴纸 /
 * 马赛克 / 选区 / 裁剪 / 翻H / 翻V / 复制 / 删除 / 撤销 / 重做 / 底色 / 相册 / 分享 / 保存。
 *
 * 工具选项栏：选中 画笔 / 直线 / 矩形 / 圆形 / 箭头 时，在主工具条下方弹出，提供
 * 颜色、线型（实线 / 虚线，仅自研形状）、线条粗细（细 / 中 / 粗）；选中形状后回显
 * 其属性并可改。
 *
 * 自研对象层：
 *  - 直线 / 矩形 / 椭圆 / 箭头由 [ShapeObjectView] 作为独立 View 加入 PhotoEditorView，
 *    可点选、拖动、删除、改属性，进自研撤销 / 重做栈；
 *  - 画笔自由手绘仍走库共享 DrawingView（残留限制：不可逐个选中 / 移动 / 删除、不支持虚线）；
 *  - 马赛克 / 选区复制 / 裁剪由 [SelectionOverlayView] 框选后映射回源位图处理；
 *  - 容器整图平移 / 双指缩放避让所有库对象与自研形状的手势。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var photoEditorView: PhotoEditorView
    private lateinit var photoEditor: PhotoEditor
    private lateinit var overlay: SelectionOverlayView
    private lateinit var container: ZoomableContainer

    private lateinit var optionBar: LinearLayout
    private lateinit var optColorRow: LinearLayout
    private lateinit var optStyleRow: LinearLayout

    private lateinit var btnBrush: Button
    private lateinit var btnLine: Button
    private lateinit var btnRect: Button
    private lateinit var btnOval: Button
    private lateinit var btnArrow: Button
    private lateinit var btnText: Button
    private lateinit var btnColor: Button
    private lateinit var btnSticker: Button
    private lateinit var btnMosaic: Button
    private lateinit var btnRegionCopy: Button
    private lateinit var btnCrop: Button
    private lateinit var btnFlipH: Button
    private lateinit var btnFlipV: Button
    private lateinit var btnCopy: Button
    private lateinit var btnDelete: Button
    private lateinit var btnUndo: Button
    private lateinit var btnRedo: Button
    private lateinit var btnBg: Button
    private lateinit var btnAlbum: Button
    private lateinit var btnShare: Button
    private lateinit var btnSave: Button

    /** 标注颜色预设板 */
    private val palette = intArrayOf(
        0xFF212121.toInt(), // 黑
        0xFFD32F2F.toInt(), // 红
        0xFF1565C0.toInt(), // 蓝
        0xFF2E7D32.toInt(), // 绿
        0xFFF9A825.toInt(), // 黄
        0xFF8D6E63.toInt(), // 棕
        0xFF6A1B9A.toInt(), // 紫
        0xFFFFFFFF.toInt()  // 白
    )

    // ---- 工具选项栏状态（随工具切换保留默认值） ----
    private var optColorIndex = 0
    private var optDashed = false
    private var optWidthIdx = 1
    private var optReversed = false

    /** 线条粗细三档：细 / 中 / 粗（px） */
    private val widths = intArrayOf(4, 10, 20)
    private val widthNames = arrayOf("细", "中", "粗")

    private enum class Tool {
        BRUSH, LINE, RECT, OVAL, ARROW, TEXT, MOSAIC, REGION_COPY, CROP
    }
    private var activeTool = Tool.BRUSH

    // ---- 自研形状对象层：当前栈 + 撤销 / 重做栈 ----
    private val shapeObjects = mutableListOf<ShapeObjectView>()
    private val shapeRedo = ArrayDeque<ShapeObjectView>()
    private var selectedShape: ShapeObjectView? = null

    private var pendingBitmap: Bitmap? = null
    /** 相册选择结果目的地：true=作为贴纸贴入，false=替换整张源图 */
    private var stickerMode = false

    // 系统相册选择：GetContent 返回 Uri，无需自行处理文件句柄
    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        val bmp = decodeUri(uri)
        if (bmp != null) {
            if (stickerMode) {
                photoEditor.addImage(bmp)
                toast("已贴入图片贴纸")
            } else {
                photoEditorView.source.setImageBitmap(bmp)
                fixDrawingViewLayout()
                toast("已导入图片")
            }
        } else {
            toast("图片读取失败")
        }
    }

    private val requestImagePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) pickImage.launch("image/*") else toast("需要相册权限才能导入图片")
        }

    private val requestStoragePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val bmp = pendingBitmap
            if (bmp != null) {
                if (granted) saveLegacy(bmp) else toast("需要存储权限才能保存图片")
            }
            pendingBitmap = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        photoEditorView = findViewById(R.id.photoEditorView)
        overlay = findViewById(R.id.selectionOverlay)
        container = findViewById(R.id.editorContainer)
        optionBar = findViewById(R.id.optionBar)
        optColorRow = findViewById(R.id.optColorRow)
        optStyleRow = findViewById(R.id.optStyleRow)

        photoEditor = PhotoEditor.Builder(this, photoEditorView)
            .setPinchTextScalable(true)
            .build()

        photoEditor.setOnPhotoEditorListener(editorListener)
        container.objectHitTest = { x, y -> hitTestObject(x, y) }

        bindButtons()
        styleButtons()
        initBlankCanvas(Color.WHITE)
        applyBrushShape()
        refreshOptionBar()
        updateUndoRedo()
    }

    // ===================== 初始化与控件绑定 =====================

    private fun bindButtons() {
        btnBrush = findViewById(R.id.btnBrush)
        btnLine = findViewById(R.id.btnLine)
        btnRect = findViewById(R.id.btnRect)
        btnOval = findViewById(R.id.btnOval)
        btnArrow = findViewById(R.id.btnArrow)
        btnText = findViewById(R.id.btnText)
        btnColor = findViewById(R.id.btnColor)
        btnSticker = findViewById(R.id.btnSticker)
        btnMosaic = findViewById(R.id.btnMosaic)
        btnRegionCopy = findViewById(R.id.btnRegionCopy)
        btnCrop = findViewById(R.id.btnCrop)
        btnFlipH = findViewById(R.id.btnFlipH)
        btnFlipV = findViewById(R.id.btnFlipV)
        btnCopy = findViewById(R.id.btnCopy)
        btnDelete = findViewById(R.id.btnDelete)
        btnUndo = findViewById(R.id.btnUndo)
        btnRedo = findViewById(R.id.btnRedo)
        btnBg = findViewById(R.id.btnBg)
        btnAlbum = findViewById(R.id.btnAlbum)
        btnShare = findViewById(R.id.btnShare)
        btnSave = findViewById(R.id.btnSave)

        btnBrush.setOnClickListener { selectTool(Tool.BRUSH) }
        btnLine.setOnClickListener { selectTool(Tool.LINE) }
        btnRect.setOnClickListener { selectTool(Tool.RECT) }
        btnOval.setOnClickListener { selectTool(Tool.OVAL) }
        btnArrow.setOnClickListener { selectTool(Tool.ARROW) }
        btnText.setOnClickListener { selectTool(Tool.TEXT) }
        btnColor.setOnClickListener { showColorDialog() }
        btnSticker.setOnClickListener { stickerMode = true; openAlbum() }
        btnMosaic.setOnClickListener { selectTool(Tool.MOSAIC) }
        btnRegionCopy.setOnClickListener { selectTool(Tool.REGION_COPY) }
        btnCrop.setOnClickListener { selectTool(Tool.CROP) }
        btnFlipH.setOnClickListener { flipSelected(true) }
        btnFlipV.setOnClickListener { flipSelected(false) }
        btnCopy.setOnClickListener { copySelected() }
        btnDelete.setOnClickListener { deleteSelected() }
        btnUndo.setOnClickListener { undo() }
        btnRedo.setOnClickListener { redo() }
        btnBg.setOnClickListener { showBgDialog() }
        btnAlbum.setOnClickListener { stickerMode = false; openAlbum() }
        btnShare.setOnClickListener { shareCanvas() }
        btnSave.setOnClickListener { saveCanvas() }
    }

    /** 生成一张与屏幕等大的指定底色空白 Bitmap 作为源图 */
    private fun initBlankCanvas(bg: Int) {
        val w = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val h = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val blank = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        blank.eraseColor(bg)
        photoEditorView.source.setImageBitmap(blank)
        fixDrawingViewLayout()
    }

    /**
     * 库 DrawingView 默认按源图边界对齐（ALIGN_TOP/BOTTOM/LEFT/RIGHT），
     * 导入非全屏图片后画布外区域画不上。这里重排为铺满整个 PhotoEditorView。
     */
    private fun fixDrawingViewLayout() {
        for (i in 0 until photoEditorView.childCount) {
            val child = photoEditorView.getChildAt(i)
            if (child.javaClass.simpleName == "DrawingView") {
                val lp = RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT,
                    RelativeLayout.LayoutParams.MATCH_PARENT
                )
                lp.addRule(RelativeLayout.CENTER_IN_PARENT)
                child.layoutParams = lp
                return
            }
        }
    }

    // ===================== 工具切换 =====================

    private fun selectTool(tool: Tool) {
        activeTool = tool
        shapeObjects.forEach { it.isSelectedShape = false }
        selectedShape = null
        refreshToolHighlight()
        when (tool) {
            Tool.TEXT -> {
                overlay.mode = SelectionOverlayView.Mode.NONE
                photoEditor.setBrushDrawingMode(false)
                refreshOptionBar()
                showTextDialog(null, "", currentColor())
            }
            Tool.MOSAIC -> {
                photoEditor.setBrushDrawingMode(false)
                overlay.mode = SelectionOverlayView.Mode.MOSAIC
                overlay.onRegionSelected = { applyMosaic(it) }
                refreshOptionBar()
            }
            Tool.REGION_COPY -> {
                photoEditor.setBrushDrawingMode(false)
                overlay.mode = SelectionOverlayView.Mode.REGION_COPY
                overlay.onRegionSelected = { applyRegionCopy(it) }
                refreshOptionBar()
            }
            Tool.CROP -> {
                photoEditor.setBrushDrawingMode(false)
                overlay.mode = SelectionOverlayView.Mode.CROP
                overlay.onRegionSelected = { applyCrop(it) }
                refreshOptionBar()
            }
            Tool.LINE, Tool.RECT, Tool.OVAL, Tool.ARROW -> {
                photoEditor.setBrushDrawingMode(false)
                overlay.mode = SelectionOverlayView.Mode.SHAPE
                overlay.previewType = shapeTypeOf(tool)
                overlay.onShapeDrawn = { start, end -> addShape(tool, start, end) }
                refreshOptionBar()
            }
            Tool.BRUSH -> {
                overlay.mode = SelectionOverlayView.Mode.NONE
                applyBrushShape()
                refreshOptionBar()
            }
        }
    }

    /** 画笔走库 DrawingView；形状对象走自研层，不再落库共享栈 */
    private fun applyBrushShape() {
        photoEditor.setBrushDrawingMode(true)
        val builder = ShapeBuilder()
            .withShapeColor(currentColor())
            .withShapeSize(widths[optWidthIdx].toFloat())
            .withShapeType(ShapeType.Brush)
        photoEditor.setShape(builder)
    }

    private fun shapeTypeOf(tool: Tool): ShapeObjectView.Type = when (tool) {
        Tool.LINE -> ShapeObjectView.Type.LINE
        Tool.RECT -> ShapeObjectView.Type.RECT
        Tool.OVAL -> ShapeObjectView.Type.OVAL
        Tool.ARROW -> ShapeObjectView.Type.ARROW
        else -> ShapeObjectView.Type.LINE
    }

    private fun currentColor() = palette[optColorIndex]

    private fun refreshToolHighlight() {
        val active = mapOf(
            Tool.BRUSH to btnBrush,
            Tool.LINE to btnLine,
            Tool.RECT to btnRect,
            Tool.OVAL to btnOval,
            Tool.ARROW to btnArrow,
            Tool.TEXT to btnText,
            Tool.MOSAIC to btnMosaic,
            Tool.REGION_COPY to btnRegionCopy,
            Tool.CROP to btnCrop
        )
        active.forEach { (tool, btn) ->
            setButtonBg(btn, tool == activeTool)
        }
    }

    // ===================== 工具选项栏 =====================

    /** 选项栏可见的工具（画笔 + 四类自研形状） */
    private fun optionBarVisible(): Boolean = when (activeTool) {
        Tool.BRUSH, Tool.LINE, Tool.RECT, Tool.OVAL, Tool.ARROW -> true
        else -> selectedShape != null
    }

    /** 选中形状后用其属性回填选项栏 */
    private fun syncOptionFromShape(shape: ShapeObjectView) {
        palette.forEachIndexed { i, c -> if (c == shape.shapeColor) optColorIndex = i }
        optDashed = shape.dashed
        widths.forEachIndexed { i, w -> if (w == shape.lineWidth.toInt()) optWidthIdx = i }
        optReversed = shape.reversed
    }

    private fun refreshOptionBar() {
        optionBar.visibility = if (optionBarVisible()) View.VISIBLE else View.GONE
        if (optionBar.visibility != View.VISIBLE) return
        optColorRow.removeAllViews()
        optStyleRow.removeAllViews()

        // 颜色色板（复用 palette）
        palette.forEachIndexed { i, col ->
            val v = View(this).apply {
                val lp = LinearLayout.LayoutParams(dp(30), dp(30))
                lp.setMargins(dp(6), dp(4), dp(6), dp(4))
                layoutParams = lp
                background = swatchDrawable(col, i == optColorIndex)
            }
            v.setOnClickListener {
                optColorIndex = i
                onOptionChanged()
                refreshOptionBar()
            }
            optColorRow.addView(v)
        }

        val isBrush = activeTool == Tool.BRUSH && selectedShape == null
        val isArrow = selectedShape?.type == ShapeObjectView.Type.ARROW || activeTool == Tool.ARROW

        // 线型：实线 / 虚线（仅自研形状；画笔库无 dash 能力，隐藏）
        if (!isBrush) {
            optStyleRow.addView(optionChip(if (optDashed) "虚线" else "实线", !optDashed) {
                optDashed = false
                onOptionChanged(); refreshOptionBar()
            })
            optStyleRow.addView(optionChip(if (optDashed) "实线" else "虚线", optDashed) {
                optDashed = true
                onOptionChanged(); refreshOptionBar()
            })
        }

        // 粗细三档
        widthNames.forEachIndexed { i, name ->
            optStyleRow.addView(optionChip(name, i == optWidthIdx) {
                optWidthIdx = i
                onOptionChanged(); refreshOptionBar()
            })
        }

        // 换向（仅箭头）
        if (isArrow) {
            optStyleRow.addView(optionChip(if (optReversed) "头端←" else "头端→", true) {
                optReversed = !optReversed
                onOptionChanged(); refreshOptionBar()
            })
        }
    }

    /** 选项变化后：优先改选中形状；否则作用于画笔 / 留存为新形状默认值 */
    private fun onOptionChanged() {
        val shape = selectedShape
        if (shape != null) {
            shape.applyStyle(currentColor(), widths[optWidthIdx].toFloat(), optDashed, optReversed)
        } else if (activeTool == Tool.BRUSH) {
            applyBrushShape()
        }
    }

    private fun optionChip(label: String, active: Boolean, onClick: () -> Unit): Button {
        val b = Button(this).apply {
            text = label
            textSize = 12f
            minimumWidth = dp(48)
            setOnClickListener { onClick() }
        }
        setChipBg(b, active)
        return b
    }

    // ===================== 自研形状对象层 =====================

    private fun addShape(tool: Tool, start: PointF, end: PointF) {
        val view = ShapeObjectView(
            this,
            shapeTypeOf(tool),
            currentColor(),
            widths[optWidthIdx].toFloat(),
            start,
            end,
            optDashed,
            optReversed
        )
        view.onTap = { selectShape(view) }
        photoEditorView.addView(view)
        shapeObjects.add(view)
        shapeRedo.clear()
        selectShape(view)
        updateUndoRedo()
    }

    private fun selectShape(view: ShapeObjectView) {
        // 清掉库内对象的选中态，避免两套选中并存；不会清除自研选中态
        photoEditor.clearHelperBox()
        shapeObjects.forEach { it.isSelectedShape = it === view }
        selectedShape = view
        syncOptionFromShape(view)
        refreshOptionBar()
    }

    private fun removeShape(view: ShapeObjectView, pushRedo: Boolean) {
        shapeObjects.remove(view)
        photoEditorView.removeView(view)
        if (pushRedo) shapeRedo.addLast(view)
        if (selectedShape === view) selectedShape = null
        refreshOptionBar()
        updateUndoRedo()
    }

    private fun undo() {
        if (shapeObjects.isNotEmpty()) {
            val view = shapeObjects.removeAt(shapeObjects.size - 1)
            photoEditorView.removeView(view)
            shapeRedo.addLast(view)
            if (selectedShape === view) selectedShape = null
        } else {
            photoEditor.undo()
        }
        refreshOptionBar()
        updateUndoRedo()
    }

    private fun redo() {
        if (shapeRedo.isNotEmpty()) {
            val view = shapeRedo.removeLast()
            photoEditorView.addView(view)
            shapeObjects.add(view)
        } else {
            photoEditor.redo()
        }
        refreshOptionBar()
        updateUndoRedo()
    }

    /**
     * 容器双指手势命中检测：遍历所有库对象视图（文字 / 贴纸 / 表情）与自研形状，
     * 落在任一对象上都不拦截，把手势交给对象自身；空白区域才走容器整图缩放。
     */
    private fun hitTestObject(rawX: Int, rawY: Int): Boolean {
        libraryViews().forEach { if (viewContainsPoint(it, rawX, rawY)) return true }
        shapeObjects.forEach { if (viewContainsPoint(it, rawX, rawY)) return true }
        return false
    }

    private fun viewContainsPoint(v: View, x: Int, y: Int): Boolean {
        if (v.width == 0 || v.height == 0) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
    }

    // ===================== 文字标注（颜色 / 加粗 / 字号） =====================

    private val textSizes = intArrayOf(24, 32, 40, 48)

    private fun showTextDialog(editView: View?, preset: String, presetColor: Int) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val et = EditText(this).apply {
            setText(preset)
            hint = "输入文字"
            textSize = 18f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minHeight = dp(120)
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setSingleLine(false)
        }

        // 读取已有文字样式（编辑场景）
        var bold = false
        var sizeIdx = 1
        var color = presetColor
        if (editView != null) {
            val textId = resources.getIdentifier("tvPhotoEditorText", "id", packageName)
            val tv = if (textId != 0) editView.findViewById<TextView>(textId) else null
            if (tv != null) {
                bold = tv.typeface?.isBold == true
                val spSize = (tv.textSize / resources.displayMetrics.scaledDensity).toInt()
                sizeIdx = textSizes.indexOfFirst { it >= spSize }.let { if (it < 0) textSizes.lastIndex else it }
                color = tv.currentTextColor
            }
        }

        val swatches = mutableListOf<View>()
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        palette.forEachIndexed { i, col ->
            val v = View(this).apply {
                val lp = LinearLayout.LayoutParams(dp(32), dp(32))
                lp.setMargins(dp(6), dp(12), dp(6), dp(12))
                layoutParams = lp
                background = swatchDrawable(col, col == color)
            }
            v.setOnClickListener {
                color = col
                swatches.forEachIndexed { j, sv ->
                    sv.background = swatchDrawable(palette[j], j == i)
                }
            }
            swatchRow.addView(v)
            swatches.add(v)
        }

        val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bChip = styleChip("B", bold) { bold = it }
        val sizeRow = chipRow(textSizes.map { "${it}" }.toTypedArray(), sizeIdx) { sizeIdx = it }
        styleRow.addView(bChip)

        container.addView(et)
        container.addView(styleRow)
        container.addView(sizeRow)
        container.addView(swatchRow)

        AlertDialog.Builder(this)
            .setTitle(if (editView == null) "添加文字" else "编辑文字")
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                val text = et.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                val style = TextStyleBuilder().apply {
                    withTextColor(color)
                    withTextSize(textSizes[sizeIdx].toFloat())
                }
                style.withTextStyle(if (bold) Typeface.BOLD else Typeface.NORMAL)

                if (editView != null) {
                    photoEditor.editText(editView, text, style)
                } else {
                    photoEditor.addText(text, style, null, null, color)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 一行可单选的文字 chip，返回行 View；选中回调下标 */
    private fun chipRow(names: Array<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val chips = mutableListOf<Button>()
        names.forEachIndexed { i, name ->
            val b = Button(this).apply {
                text = name
                textSize = 13f
                minimumWidth = dp(44)
                setOnClickListener {
                    onPick(i)
                    chips.forEachIndexed { j, c -> setChipBg(c, j == i) }
                }
            }
            setChipBg(b, i == selected)
            row.addView(b)
            chips.add(b)
        }
        return row
    }

    /** 加粗这类可开关 chip */
    private fun styleChip(label: String, selected: Boolean, onToggle: (Boolean) -> Unit): Button {
        var on = selected
        return Button(this).apply {
            text = label
            textSize = 13f
            minimumWidth = dp(44)
            setChipBg(this, on)
            setOnClickListener {
                on = !on
                onToggle(on)
                setChipBg(this, on)
            }
        }
    }

    private fun setChipBg(btn: Button, active: Boolean) {
        val gd = GradientDrawable()
        gd.shape = GradientDrawable.RECTANGLE
        gd.cornerRadius = dp(6).toFloat()
        if (active) {
            gd.setColor(0xFF1565C0.toInt())
            btn.setTextColor(Color.WHITE)
        } else {
            gd.setColor(0xFFFFFFFF.toInt())
            gd.setStroke(dp(1), 0xFFDDDDDD.toInt())
            btn.setTextColor(0xFF212121.toInt())
        }
        btn.background = gd
    }

    private fun showColorDialog() {
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val swatches = mutableListOf<View>()
        palette.forEachIndexed { i, col ->
            val v = View(this).apply {
                val lp = LinearLayout.LayoutParams(dp(36), dp(36))
                lp.setMargins(dp(6), 0, dp(6), 0)
                layoutParams = lp
                background = swatchDrawable(col, i == optColorIndex)
            }
            v.setOnClickListener {
                optColorIndex = i
                swatches.forEachIndexed { j, sv ->
                    sv.background = swatchDrawable(palette[j], j == i)
                }
                onOptionChanged()
            }
            swatchRow.addView(v)
            swatches.add(v)
        }
        AlertDialog.Builder(this)
            .setTitle("选择颜色")
            .setView(swatchRow)
            .setNegativeButton("关闭", null)
            .show()
    }

    /** 新建空白画布底色：白 / 黑 / 预设灰 + 颜色板 */
    private fun showBgDialog() {
        val bgColors = intArrayOf(Color.WHITE, Color.BLACK, 0xFFECEFF1.toInt()) + palette
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        bgColors.forEachIndexed { _, col ->
            val v = View(this).apply {
                val lp = LinearLayout.LayoutParams(dp(36), dp(36))
                lp.setMargins(dp(6), 0, dp(6), 0)
                layoutParams = lp
                background = swatchDrawable(col, false)
            }
            v.setOnClickListener {
                initBlankCanvas(col)
                toast("已切换画布底色")
            }
            swatchRow.addView(v)
        }
        AlertDialog.Builder(this)
            .setTitle("画布底色（新建空白画布）")
            .setView(swatchRow)
            .setNegativeButton("关闭", null)
            .show()
    }

    // ===================== 框选区域：马赛克 / 选区复制 / 裁剪 =====================

    private fun sourceBitmap(): Bitmap? {
        val drawable = photoEditorView.source.drawable ?: return null
        return (drawable as? BitmapDrawable)?.bitmap
    }

    /** 把覆盖层上的 View 坐标选区映射到源位图坐标 */
    private fun toBitmapRect(region: RectF): Rect? {
        val bmp = sourceBitmap() ?: return null
        val iv = photoEditorView.source
        val db = iv.drawable?.bounds ?: return null
        if (db.width() == 0 || db.height() == 0) return null

        val ivLoc = IntArray(2); iv.getLocationOnScreen(ivLoc)
        val pevLoc = IntArray(2); photoEditorView.getLocationOnScreen(pevLoc)
        val offsetX = ivLoc[0] - pevLoc[0]
        val offsetY = ivLoc[1] - pevLoc[1]

        val sx = bmp.width.toFloat() / db.width()
        val sy = bmp.height.toFloat() / db.height()
        val left = ((region.left - offsetX - db.left) * sx).toInt().coerceIn(0, bmp.width)
        val top = ((region.top - offsetY - db.top) * sy).toInt().coerceIn(0, bmp.height)
        val right = ((region.right - offsetX - db.left) * sx).toInt().coerceIn(0, bmp.width)
        val bottom = ((region.bottom - offsetY - db.top) * sy).toInt().coerceIn(0, bmp.height)
        if (right - left < 4 || bottom - top < 4) return null
        return Rect(left, top, right, bottom)
    }

    private fun applyMosaic(region: RectF) {
        val bmp = sourceBitmap() ?: run { toast("无可用源图"); return }
        val br = toBitmapRect(region) ?: run { toast("选区无效"); return }
        val block = maxOf(8, bmp.width / 64)
        val mosaic = pixelate(bmp, br, block)
        photoEditor.addImage(mosaic)
        placeStickerAt(region)
        toast("马赛克已添加")
    }

    private fun applyRegionCopy(region: RectF) {
        val bmp = sourceBitmap() ?: run { toast("无可用源图"); return }
        val br = toBitmapRect(region) ?: run { toast("选区无效"); return }
        val copy = Bitmap.createBitmap(bmp, br.left, br.top, br.width(), br.height())
        photoEditor.addImage(copy)
        placeStickerAt(region)
        toast("已复制选区图层")
    }

    private fun applyCrop(region: RectF) {
        val bmp = sourceBitmap() ?: run { toast("无可用源图"); return }
        val br = toBitmapRect(region) ?: run { toast("选区无效"); return }
        val cropped = Bitmap.createBitmap(bmp, br.left, br.top, br.width(), br.height())
        photoEditorView.source.setImageBitmap(cropped)
        fixDrawingViewLayout()
        toast("已裁剪")
    }

    /** 把刚 addImage 贴入的贴纸定位到选区位置（库默认居中落位） */
    private fun placeStickerAt(region: RectF) {
        val view = photoEditorView.getChildAt(photoEditorView.childCount - 1) ?: return
        val lp = view.layoutParams as? RelativeLayout.LayoutParams ?: return
        lp.removeRule(RelativeLayout.CENTER_IN_PARENT)
        lp.addRule(RelativeLayout.ALIGN_PARENT_LEFT)
        lp.addRule(RelativeLayout.ALIGN_PARENT_TOP)
        lp.leftMargin = region.left.toInt()
        lp.topMargin = region.top.toInt()
        view.layoutParams = lp
    }

    private fun pixelate(src: Bitmap, region: Rect, block: Int): Bitmap {
        val w = region.width()
        val h = region.height()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var by = 0
        while (by < h) {
            val bh = minOf(block, h - by)
            var bx = 0
            while (bx < w) {
                val bw = minOf(block, w - bx)
                val srcX = (region.left + bx).coerceIn(0, src.width - 1)
                val srcY = (region.top + by).coerceIn(0, src.height - 1)
                paint.color = src.getPixel(srcX, srcY)
                canvas.drawRect(
                    RectF(bx.toFloat(), by.toFloat(), (bx + bw).toFloat(), (by + bh).toFloat()),
                    paint
                )
                bx += block
            }
            by += block
        }
        return out
    }

    // ===================== 选中对象：复制 / 删除 / 翻转 =====================

    /**
     * 库未暴露“当前选中对象”的公开入口，这里通过反射读取内部 viewState.currentSelectedView。
     */
    private fun selectedView(): View? {
        return try {
            val state = viewState()
            val curField = state.javaClass.declaredFields.first { it.name == "currentSelectedView" }
            curField.isAccessible = true
            curField.get(state) as? View
        } catch (e: Throwable) {
            null
        }
    }

    /** 反射读取内部 viewState；addedViews 为库内全部图形视图（文字 / 贴纸 / 表情） */
    private fun viewState(): Any {
        val impl = photoEditor as Any
        val stateField = impl.javaClass.declaredFields.first { it.name == "viewState" }
        stateField.isAccessible = true
        return stateField.get(impl)!!
    }

    private fun libraryViews(): List<View> {
        return try {
            val state = viewState()
            val listField = state.javaClass.declaredFields.first { it.name == "addedViews" }
            listField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (listField.get(state) as? List<View>) ?: emptyList()
        } catch (e: Throwable) {
            emptyList()
        }
    }

    private fun copySelected() {
        // 自研形状对象暂不支持复制（残留限制）
        selectedShape?.let {
            toast("形状对象暂不支持复制")
            return
        }
        val sel = selectedView()
        if (sel == null) {
            toast("先点选要复制的对象")
            return
        }
        val textId = resources.getIdentifier("tvPhotoEditorText", "id", packageName)
        val tv = if (textId != 0) sel.findViewById<TextView>(textId) else null
        if (tv != null) {
            val text = tv.text.toString()
            if (text.isEmpty()) {
                toast("文字内容为空")
                return
            }
            val color = tv.currentTextColor
            val style = TextStyleBuilder().apply {
                withTextColor(color)
                withTextSize(TEXT_SIZE)
            }
            val pos = Position(dp(40), dp(40))
            photoEditor.addText(text, style, pos, null, color)
            toast("已复制文字")
            return
        }
        val imgId = resources.getIdentifier("imgPhotoEditorImage", "id", packageName)
        val iv = if (imgId != 0) sel.findViewById<ImageView>(imgId) else null
        val bmp = iv?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
        if (iv != null && bmp != null) {
            photoEditor.addImage(bmp)
            toast("已复制图片贴纸")
        } else {
            toast("当前对象类型暂不支持复制")
        }
    }

    private fun deleteSelected() {
        selectedShape?.let {
            removeShape(it, true)
            return
        }
        val sel = selectedView()
        if (sel == null) {
            toast("先点选要删除的对象")
            return
        }
        val closeId = resources.getIdentifier("imgPhotoEditorClose", "id", packageName)
        val closeBtn = if (closeId != 0) sel.findViewById<View>(closeId) else null
        if (closeBtn != null) {
            // 复用库自身的删除按钮回调，走 GraphicManager.removeView 的撤销栈流程
            closeBtn.performClick()
            updateUndoRedo()
        } else {
            toast("无法删除该对象")
        }
    }

    /** 对选中图片贴纸做水平 / 垂直翻转（scaleX / scaleY = -1，再次点击还原） */
    private fun flipSelected(horizontal: Boolean) {
        val sel = selectedView()
        if (sel == null) {
            toast("先点选要翻转的图片贴纸")
            return
        }
        val imgId = resources.getIdentifier("imgPhotoEditorImage", "id", packageName)
        val iv = if (imgId != 0) sel.findViewById<ImageView>(imgId) else null
        if (iv == null) {
            toast("仅图片贴纸支持翻转")
            return
        }
        if (horizontal) {
            iv.scaleX = if (iv.scaleX < 0) 1f else -1f
        } else {
            iv.scaleY = if (iv.scaleY < 0) 1f else -1f
        }
    }

    // ===================== 相册导入 =====================

    private fun openAlbum() {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
            pickImage.launch("image/*")
        } else {
            requestImagePermission.launch(perm)
        }
    }

    private fun decodeUri(uri: Uri): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val maxDim = 2048
            val opts = BitmapFactory.Options()
            opts.inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            opts.inJustDecodeBounds = false
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (e: Throwable) {
            null
        }
    }

    private fun calculateSampleSize(w: Int, h: Int, maxDim: Int): Int {
        if (w <= 0 || h <= 0) return 1
        var sample = 1
        var longSide = maxOf(w, h)
        while (longSide / sample > maxDim) sample *= 2
        return sample
    }

    // ===================== 保存到相册 =====================

    private fun saveCanvas() {
        val settings = SaveSettings.Builder()
            .setTransparencyEnabled(false) // 白底导出，避免透明背景
            .setClearViewsEnabled(false)    // 保存后保留画布与标注
            .build()
        photoEditor.saveAsBitmap(settings, object : OnSaveBitmap {
            override fun onBitmapReady(saveBitmap: Bitmap) {
                val bitmap = saveBitmap
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveScoped(bitmap)
                } else {
                    if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        saveLegacy(bitmap)
                    } else {
                        pendingBitmap = bitmap
                        requestStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    }
                }
            }
        })
    }

    /** Android 10+：MediaStore 插入，免存储权限 */
    private fun saveScoped(bmp: Bitmap) {
        val name = "Huatu_${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Huatu")
        }
        val uri: Uri? = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            toast("保存失败：无法写入相册")
            return
        }
        contentResolver.openOutputStream(uri).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        toast("已保存到相册（Pictures/Huatu）")
    }

    /** Android 9 及以下：写公共 Pictures 目录并触发媒体扫描 */
    private fun saveLegacy(bmp: Bitmap) {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "Huatu"
        )
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "Huatu_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("image/png"), null)
        toast("已保存到相册（Pictures/Huatu）")
    }

    // ===================== 系统分享 =====================

    private fun shareCanvas() {
        val settings = SaveSettings.Builder()
            .setTransparencyEnabled(false)
            .setClearViewsEnabled(false)
            .build()
        photoEditor.saveAsBitmap(settings, object : OnSaveBitmap {
            override fun onBitmapReady(saveBitmap: Bitmap) {
                shareBitmap(saveBitmap)
            }
        })
    }

    private fun shareBitmap(bmp: Bitmap) {
        val dir = File(cacheDir, "shared")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "Huatu_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "分享画图"))
    }

    // ===================== 监听与状态 =====================

    private val editorListener = object : OnPhotoEditorListener {
        override fun onEditTextChangeListener(rootView: View, text: String, colorCode: Int) {
            showTextDialog(rootView, text, colorCode)
        }

        override fun onAddViewListener(viewType: ViewType, numberOfAddedViews: Int) {
            updateUndoRedo()
        }

        override fun onRemoveViewListener(viewType: ViewType, numberOfAddedViews: Int) {
            updateUndoRedo()
        }

        override fun onStartViewChangeListener(viewType: ViewType) {}
        override fun onStopViewChangeListener(viewType: ViewType) {}
        override fun onTouchSourceImage(event: android.view.MotionEvent) {}
    }

    private fun updateUndoRedo() {
        btnUndo.isEnabled = shapeObjects.isNotEmpty() || photoEditor.isUndoAvailable
        btnRedo.isEnabled = shapeRedo.isNotEmpty() || photoEditor.isRedoAvailable
    }

    // ===================== 控件样式 =====================

    private fun styleButtons() {
        listOf(
            btnBrush, btnLine, btnRect, btnOval, btnArrow, btnText, btnColor,
            btnSticker, btnMosaic, btnRegionCopy, btnCrop, btnFlipH, btnFlipV,
            btnCopy, btnDelete, btnUndo, btnRedo, btnBg, btnAlbum, btnShare, btnSave
        ).forEach { setButtonBg(it, false) }
        refreshToolHighlight()
    }

    private fun setButtonBg(btn: Button, active: Boolean) {
        val gd = GradientDrawable()
        gd.shape = GradientDrawable.RECTANGLE
        gd.cornerRadius = dp(8).toFloat()
        if (active) {
            gd.setColor(0xFF1565C0.toInt())
            btn.setTextColor(Color.WHITE)
        } else {
            gd.setColor(0xFFFFFFFF.toInt())
            gd.setStroke(dp(1), 0xFFDDDDDD.toInt())
            btn.setTextColor(0xFF212121.toInt())
        }
        btn.background = gd
    }

    private fun swatchDrawable(color: Int, selected: Boolean): GradientDrawable {
        val gd = GradientDrawable()
        gd.shape = GradientDrawable.OVAL
        gd.setColor(color)
        gd.setStroke(dp(if (selected) 3 else 1), if (selected) 0xFF333333.toInt() else 0x33000000)
        return gd
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val TEXT_SIZE = 36f
    }
}
