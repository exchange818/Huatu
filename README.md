# 画图（Huatu）

基于 Android 原生（Kotlin）与第三方库 [PhotoEditor](https://github.com/burhanrashid52/PhotoEditor) 3.1.1 的图片标注应用。包名 `com.huatu.app`，应用显示名「画图」。当前版本 **v0.3**（versionCode 3）。

## 功能说明

### A. 标注对象

- **画笔**：自由手绘，走库共享 DrawingView；颜色与粗细可调。
- **直线 / 矩形 / 椭圆 / 箭头**：v0.3 起改为自研 `ShapeObjectView`（独立 View，加入 PhotoEditorView 内），可点选高亮、单指拖动移动、删除；自研层维护自己的撤销 / 重做栈。箭头头随线段长度按比例绘制。
- **文字标注**：弹出输入框，支持加粗、斜体、下划线、左 / 中 / 右对齐、字号（24/32/40/48）、颜色、系统字体族（默认 / 衬线 / 等宽）；新增文字即处于选中态、可单指拖动；长按已有文字可再次弹出编辑框。
- **图片贴纸**：从相册选图，通过库 `addImage(Bitmap)` 作为可移动、可缩放的独立贴纸对象贴入画布；与「替换整张源图」的相册导入分开。
- **撤销 / 重做**：优先消费自研形状对象栈，栈空后再调用库 `undo()` / `redo()`，覆盖画笔、标注对象与历史。
- **相册导入**：系统图片选择器（`ACTION_GET_CONTENT`，`image/*`）取图替换整张源图；按版本申请 `READ_MEDIA_IMAGES`（Android 13+）或 `READ_EXTERNAL_STORAGE`（旧版）。导入后 DrawingView 重排为铺满整个编辑区，画布外区域也能画。

### B. 自研覆盖层 / 组合实现

- **马赛克**：框选矩形区域，把源图该区域像素化后作为可移动贴纸覆盖对象。
- **选区复制**：框选矩形区域裁成独立位图，以 `addImage` 作为独立图层贴回。
- **裁剪**：框选区域后裁剪源位图并替换源图。
- **镜像翻转**：对选中的图片贴纸做水平 / 垂直翻转（`scaleX` / `scaleY = -1`，再次点击还原）。
- **空白画布底色**：白 / 黑 / 预设灰 + 颜色板，新建空白画布时可选底色。
- **系统分享**：渲染成品位图落缓存，经 FileProvider 走 `ACTION_SEND` 分享 PNG。
- **画布整体平移 / 缩放**：自研 `ZoomableContainer` 包裹 `PhotoEditorView`，双指缩放、单指拖动；存在选中对象时，落在对象上的手势交给对象，不被容器整图缩放抢占。
- **保存到相册**：渲染结果存 PNG，写入 `Pictures/Huatu`。Android 10+ 走 MediaStore 免权限；Android 9 及以下申请 `WRITE_EXTERNAL_STORAGE` 后写公共 Pictures 并触发媒体扫描。

## 工具条布局（v0.3）

工具条由「横向单行滚动」改为 **GridLayout 网格布局**：

- **每行列数**：固定 8 列，按钮等宽均分（`layout_columnWeight=1`，宽度 0dp）。
- **按钮尺寸**：高 36dp，字号 11sp，外边距 2dp；按钮图标（若有）随按钮等比缩小。
- **文字可读**：`singleLine` + 11sp，长标签已缩短为「选区」「翻H」「翻V」，文字不截断。
- **多行排列**：工具数量超过一行时自动折行到下一行，列对齐；外层 `ScrollView` 允许纵向滚动，多行不被固定单行高度裁切。

工具条从左到右、按行依次为：

`画笔` `直线` `矩形` `圆形` `箭头` `文字` `颜色` `贴纸` `马赛克` `选区` `裁剪` `翻H` `翻V` `复制` `删除` `撤销` `重做` `底色` `相册` `分享` `保存`

- 画笔 / 直线 / 矩形 / 圆形 / 箭头 / 文字 / 马赛克 / 选区 / 裁剪为工具项，选中后高亮（蓝色底白字）；其余为动作按钮。
- 布局在 `app/src/main/res/layout/activity_main.xml`，按钮样式在 `res/values/styles.xml` 的 `ToolButton`。

## 技术栈与版本

| 项 | 版本 / 配置 |
| --- | --- |
| 语言 | Kotlin 1.8.20 |
| Android Gradle Plugin | 7.4.2 |
| Gradle | 7.6.4 |
| compileSdk / targetSdk | 33 |
| minSdk | 21 |
| AndroidX | 已开启（`android.useAndroidX=true`） |
| androidx.appcompat | 1.6.1 |
| androidx.core-ktx | 1.10.1 |
| PhotoEditor | 3.1.1（Maven Central） |

## 构建命令

在工程根目录 `Huatu/` 下执行（本机沙箱 JDK 17、SDK 位于 `/home/user/android-sdk`）：

```bash
export JAVA_HOME=/home/user/tools/jdk-17.0.2
export PATH=$JAVA_HOME/bin:$PATH
/home/user/tools/gradle-7.6.4/bin/gradle assembleDebug --console=plain
```

产物：`app/build/outputs/apk/debug/app-debug.apk`（debug 签名）。

## 自行补实现（库缺口说明）

PhotoEditor 3.1.1 只提供基础绘制、对象拖动 / 缩放、撤销重做与渲染导出，下列能力由本工程自行实现：

1. **自研形状对象层**：库形状画在私有共享栈上，无逐对象视图、无命中测试。v0.3 用 `ShapeObjectView` 承载直线 / 矩形 / 椭圆 / 箭头，加入 PhotoEditorView 子树以保证进入导出位图，实现点选、拖动、删除与独立撤销重做。
2. **马赛克**：库无像素化能力。`SelectionOverlayView` 框选矩形区域，映射回源位图坐标后按块取色像素化，再 `addImage` 成贴纸覆盖层。
3. **选区复制**：库无选区复制。框选区域裁成独立位图后 `addImage` 作为独立图层贴回。
4. **裁剪**：库无裁剪。框选区域裁剪源位图后替换源 ImageView。
5. **镜像翻转**：库无翻转 API。对选中贴纸的 ImageView 做 `scaleX` / `scaleY = -1`，再次点击还原。
6. **选中对象复制**：库没有 duplicate / copy API。反射读取内部 `viewState.currentSelectedView`；文字对象读取文本与样式后再次 `addText`，图片贴纸读取位图后 `addImage`，偏移落位生成复制件。
7. **画布双指平移 / 缩放**：库本身只对单个标注对象做缩放，不平移、缩放源画布。自研 `ZoomableContainer` 用 `ScaleGestureDetector` + 拖动平移包裹 `PhotoEditorView`，并按命中测试避让对象手势。
8. **系统分享**：库只回调渲染 Bitmap。本工程落缓存文件，经 FileProvider 生成 `content://` URI 走分享面板。
9. **相册导入 / 存相册 / 空白底色**：库不提供入口与落盘流程，均为本页自研。

## v0.3 缺陷修复对照

| 缺陷 | 根因（库架构） | 修复方式 | 状态 |
| --- | --- | --- | --- |
| 形状 / 线条画上去不可再编辑 | 库形状在私有 `drawShapes` 共享栈，无逐对象视图、无命中测试 | 直线 / 矩形 / 椭圆 / 箭头改为自研 `ShapeObjectView`，加入 PhotoEditorView，可点选 / 拖动 / 删除，独立撤销重做 | 已解决（自由手绘除外，见残留限制） |
| 箭头入口 / 绘制不可用 | 工具入口与绘制链路断链 | 「箭头」按钮绑定 ARROW 工具，进入 SHAPE 覆盖层拖拽模式，抬手生成箭头视图；箭头头随长度比例绘制 | 已解决 |
| 导入图片后绘图被限制在图片范围内 | DrawingView 按源图边界 ALIGN 对齐，图外不可画 | 源位图设置后将 DrawingView 重排为 MATCH_PARENT + CENTER_IN_PARENT，去掉 ALIGN_* 规则 | 已解决 |
| 文字对象固定、不能移动 / 改字号颜色样式 | 容器在双指时无条件拦截，抢走对象手势；新增文字需选中态 | 容器按命中测试决定是否拦截，对象上的手势交给对象；新增文字即选中，长按弹编辑框，回写生效 | 已解决（双指对象缩放不被抢） |

## 限制与未实现（如实标注）

### 残留限制

- **自由手绘笔迹不可逐个选中**：画笔仍走库共享 DrawingView，库架构上无法逐个选中 / 移动 / 删除；这是库硬限制，本期未自研逐笔迹层。
- **形状对象无缩放手柄 / 改色面板**：自研 `ShapeObjectView` 支持点选、拖动、删除；选中后暂无四角缩放手柄，也未做选中后改颜色 / 线宽面板。
- **多选未实现**：库为单选视图模型，复制 / 删除 / 缩放 / 翻转均作用于当前选中对象；未做多选批量操作。
- **五角星 / 三角形**：库 `ShapeType` 仅有 Brush / Line / Rectangle / Oval / Arrow，无 Star / Triangle，未自研多边形覆盖层。
- **对象 / 画布锁定**：未实现。
- **字体**：仅使用系统字体族（默认 / 衬线 / 等宽），未打包 MarkArea 的付费字体；无字体市场。
- **平行轨道线（平行通道线）**：未实现。库不支持两条线成组操作，自研分组对象交互成本高，本期列为限制。
- **对象旋转**：仅保留库内双指旋转能力，未单独做旋转手柄。
- **整体缩放与对象缩放叠加边界**：已做对象手势避让，但极端缩放叠加场景的边界未完全穷举。
- **形状对象复制**：自研形状暂不支持复制（复制仅支持文字与图片贴纸）。
- **文字编辑入口**：单击仅选中，再次单击不直接触发编辑；编辑样式 / 内容需长按文字弹出编辑框。
- 滤镜、表情、贴纸市场、网络图片搜索、截图自动检测与通知弹窗均未启用。

## 许可

- 本工程自身源码采用 **CC0 1.0 公共领域**（可商用，详见 `LICENSE`）。
- 第三方库 PhotoEditor 由 Burhanuddin Rashid 于 2022 年发布，采用 **MIT 许可证**，归属与全文见 `THIRD_PARTY_NOTICES.md`。
