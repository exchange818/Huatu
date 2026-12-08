package com.huatu.app

import android.Manifest
import android.app.AlertDialog
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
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
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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

/**
 * 画图：基于 PhotoEditor 3.1.1 的原生标注应用。
 *
 * 工具条（顶部横向排列）：画笔 / 矩形 / 圆形 / 箭头 / 文字 / 颜色 / 复制 / 删除 / 撤销 / 重做 / 相册 / 保存。
 *
 * 库缺口的自研实现：
 *  - 复制选中对象：库无 duplicate API，本页对选中文字对象读取文本与颜色后重新 addText；
 *  - 画布整体平移 / 双指缩放：库只缩放单个标注对象，自研 [ZoomableContainer] 包裹 PhotoEditorView；
 *  - 相册导入：系统选择器取 Uri 后解码载入源图，并按 Android 版本申请图片权限；
 *  - 保存到相册：库回渲染 Bitmap，本页按 Scoped Storage / 旧版外部存储两条路径写入 Pictures/Huatu；
 *  - 空白画布：启动即生成一张白色 Bitmap 作为源图。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var photoEditorView: PhotoEditorView
    private lateinit var photoEditor: PhotoEditor

    private lateinit var btnBrush: Button
    private lateinit var btnRect: Button
    private lateinit var btnOval: Button
    private lateinit var btnArrow: Button
    private lateinit var btnText: Button
    private lateinit var btnColor: Button
    private lateinit var btnCopy: Button
    private lateinit var btnDelete: Button
    private lateinit var btnUndo: Button
    private lateinit var btnRedo: Button
    private lateinit var btnAlbum: Button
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
    private var colorIndex = 0

    private enum class Tool { BRUSH, RECT, OVAL, ARROW, TEXT }
    private var activeTool = Tool.BRUSH

    private var pendingBitmap: Bitmap? = null

    // 系统相册选择：GetContent 返回 Uri，无需自行处理文件句柄
    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        val bmp = decodeUri(uri)
        if (bmp != null) {
            photoEditorView.source.setImageBitmap(bmp)
            toast("已导入图片")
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

        photoEditor = PhotoEditor.Builder(this, photoEditorView)
            .setPinchTextScalable(true)
            .build()

        photoEditor.setOnPhotoEditorListener(editorListener)

        bindButtons()
        styleButtons()
        initBlankCanvas()
        applyBrushShape()
        updateUndoRedo()
    }

    // ===================== 初始化与控件绑定 =====================

    private fun bindButtons() {
        btnBrush = findViewById(R.id.btnBrush)
        btnRect = findViewById(R.id.btnRect)
        btnOval = findViewById(R.id.btnOval)
        btnArrow = findViewById(R.id.btnArrow)
        btnText = findViewById(R.id.btnText)
        btnColor = findViewById(R.id.btnColor)
        btnCopy = findViewById(R.id.btnCopy)
        btnDelete = findViewById(R.id.btnDelete)
        btnUndo = findViewById(R.id.btnUndo)
        btnRedo = findViewById(R.id.btnRedo)
        btnAlbum = findViewById(R.id.btnAlbum)
        btnSave = findViewById(R.id.btnSave)

        btnBrush.setOnClickListener { selectTool(Tool.BRUSH) }
        btnRect.setOnClickListener { selectTool(Tool.RECT) }
        btnOval.setOnClickListener { selectTool(Tool.OVAL) }
        btnArrow.setOnClickListener { selectTool(Tool.ARROW) }
        btnText.setOnClickListener { selectTool(Tool.TEXT) }
        btnColor.setOnClickListener { showColorDialog() }
        btnCopy.setOnClickListener { copySelected() }
        btnDelete.setOnClickListener { deleteSelected() }
        btnUndo.setOnClickListener { if (photoEditor.undo()) updateUndoRedo() }
        btnRedo.setOnClickListener { if (photoEditor.redo()) updateUndoRedo() }
        btnAlbum.setOnClickListener { openAlbum() }
        btnSave.setOnClickListener { saveCanvas() }
    }

    /** 启动即白色空白画布：生成一张与屏幕等大的白色 Bitmap 作为源图 */
    private fun initBlankCanvas() {
        val w = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val h = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val white = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        white.eraseColor(Color.WHITE)
        photoEditorView.source.setImageBitmap(white)
    }

    // ===================== 工具切换 =====================

    private fun selectTool(tool: Tool) {
        activeTool = tool
        refreshToolHighlight()
        when (tool) {
            Tool.TEXT -> {
                photoEditor.setBrushDrawingMode(false)
                showTextDialog(null, "", currentColor())
            }
            else -> applyBrushShape()
        }
    }

    /** 根据当前工具与颜色，向 DrawingView 配置画笔 / 形状 */
    private fun applyBrushShape() {
        val color = currentColor()
        photoEditor.setBrushDrawingMode(true)
        val builder = ShapeBuilder()
            .withShapeColor(color)
            .withShapeSize(if (activeTool == Tool.BRUSH) BRUSH_SIZE else SHAPE_SIZE)
        when (activeTool) {
            Tool.BRUSH -> builder.withShapeType(ShapeType.Brush)
            Tool.RECT -> builder.withShapeType(ShapeType.Rectangle)
            Tool.OVAL -> builder.withShapeType(ShapeType.Oval)
            Tool.ARROW -> builder.withShapeType(ShapeType.Arrow())
            Tool.TEXT -> photoEditor.setBrushDrawingMode(false)
        }
        photoEditor.setShape(builder)
    }

    private fun currentColor() = palette[colorIndex]

    private fun refreshToolHighlight() {
        val active = mapOf(
            Tool.BRUSH to btnBrush,
            Tool.RECT to btnRect,
            Tool.OVAL to btnOval,
            Tool.ARROW to btnArrow,
            Tool.TEXT to btnText
        )
        active.forEach { (tool, btn) ->
            setButtonBg(btn, tool == activeTool)
        }
    }

    // ===================== 文字标注 =====================

    private fun showTextDialog(editView: View?, preset: String, presetColor: Int) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val et = EditText(this).apply {
            setText(preset)
            hint = "输入文字"
            textSize = 18f
            setTypeface(typeface, Typeface.NORMAL)
        }

        var color = presetColor
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val swatches = mutableListOf<View>()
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

        container.addView(et)
        container.addView(swatchRow)

        AlertDialog.Builder(this)
            .setTitle(if (editView == null) "添加文字" else "编辑文字")
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                val text = et.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                if (editView != null) {
                    photoEditor.editText(editView, text, color)
                } else {
                    val style = TextStyleBuilder().apply {
                        withTextColor(color)
                        withTextSize(TEXT_SIZE)
                    }
                    // 居中落位；Position 为像素坐标，null 表示居中
                    photoEditor.addText(text, style, null, null, color)
                }
            }
            .setNegativeButton("取消", null)
            .show()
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
                background = swatchDrawable(col, i == colorIndex)
            }
            v.setOnClickListener {
                colorIndex = i
                swatches.forEachIndexed { j, sv ->
                    sv.background = swatchDrawable(palette[j], j == i)
                }
                if (activeTool != Tool.TEXT) applyBrushShape()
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

    // ===================== 选中对象：复制 / 删除 =====================

    /**
     * 库未暴露“当前选中对象”的公开入口，这里通过反射读取内部 viewState.currentSelectedView。
     * 内部类在 JVM 层仍是可反射访问的普通类。
     */
    private fun selectedView(): View? {
        return try {
            val impl = photoEditor as Any
            val stateField = impl.javaClass.declaredFields.first { it.name == "viewState" }
            stateField.isAccessible = true
            val state = stateField.get(impl)
            val curField = state.javaClass.declaredFields.first { it.name == "currentSelectedView" }
            curField.isAccessible = true
            curField.get(state) as? View
        } catch (e: Throwable) {
            null
        }
    }

    private fun copySelected() {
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
            // 复制件相对原件偏移落位，避免完全重叠
            val pos = Position(dp(40), dp(40))
            photoEditor.addText(text, style, pos, null, color)
            toast("已复制")
        } else {
            // 画笔 / 形状画在共享画布层，库不支持逐个复制；仅文字（贴纸）对象可重复
            toast("当前对象类型暂不支持复制")
        }
    }

    private fun deleteSelected() {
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
        btnUndo.isEnabled = photoEditor.isUndoAvailable
        btnRedo.isEnabled = photoEditor.isRedoAvailable
    }

    // ===================== 控件样式 =====================

    private fun styleButtons() {
        listOf(
            btnBrush, btnRect, btnOval, btnArrow, btnText, btnColor,
            btnCopy, btnDelete, btnUndo, btnRedo, btnAlbum, btnSave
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
        private const val BRUSH_SIZE = 12f
        private const val SHAPE_SIZE = 14f
        private const val TEXT_SIZE = 36f
    }
}
