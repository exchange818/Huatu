# 画图（Huatu）

基于 Android 原生（Kotlin）与第三方库 [PhotoEditor](https://github.com/burhanrashid52/PhotoEditor) 3.1.1 的图片标注应用。包名 `com.huatu.app`，应用显示名「画图」。

## 功能说明

- **空白画布**：启动即呈现一张白色空白画布，可直接在上面标注。
- **相册导入**：通过系统图片选择器（`ACTION_GET_CONTENT`，`image/*`）选取本地图片并载入源图；按 Android 版本申请 `READ_MEDIA_IMAGES`（Android 13+）或 `READ_EXTERNAL_STORAGE`（旧版）。
- **标注工具**
  - 画笔：自由手绘。
  - 矩形：拖拽绘制矩形。
  - 圆形：拖拽绘制椭圆（圆形）。
  - 箭头：拖拽绘制带箭头的线段。
  - 文字：弹出输入框，可输入文字并选择颜色；点击已有文字可再次编辑。
  - 颜色：弹出色板选择标注颜色，作用于当前画笔 / 形状 / 后续文字。
- **标注对象操作**：点击选中当前对象；可拖拽移动；选中对象支持库内双指缩放（文字贴纸）；复制当前选中对象；删除当前选中对象。
- **撤销 / 重做**：接入库的 `undo()` / `redo()`，覆盖画笔、形状与标注对象历史。
- **画布整体平移 / 缩放**：双指在空白区域缩放，单指拖动平移，源图与标注覆盖层整体同步移动。
- **保存到相册**：把渲染结果存为 PNG，写入 `Pictures/Huatu`。Android 10+ 走 MediaStore 免权限；Android 9 及以下申请 `WRITE_EXTERNAL_STORAGE` 后写公共 Pictures 并触发媒体扫描。

## 工具条布局

顶部一条横向可滚动工具条，从左到右依次为：

`画笔` `矩形` `圆形` `箭头` `文字` `颜色` `复制` `删除` `撤销` `重做` `相册` `保存`

- 画笔 / 矩形 / 圆形 / 箭头 / 文字为工具项，选中后高亮（蓝色底白字）；其余为动作按钮。
- 工具条在 `app/src/main/res/layout/activity_main.xml` 中声明，按钮样式在 `MainActivity` 中以代码绘制圆角背景。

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

1. **复制选中对象**：库没有 duplicate / copy API。本工程通过反射读取内部 `viewState.currentSelectedView`，识别选中的文字对象，读取其文本与颜色后再次 `addText`，偏移落位生成复制件。画笔 / 形状绘制在共享画布层，库不支持逐个复制，按钮对这类对象给出提示。
2. **画布双指平移 / 缩放**：库本身只对单个标注对象做缩放，并不平移、缩放源画布。本工程自研 `ZoomableContainer`（`app/src/main/java/com/huatu/app/ZoomableContainer.kt`），用 `ScaleGestureDetector` + 拖动平移包裹 `PhotoEditorView`，使源图与覆盖层整体同步平移、缩放。
3. **相册导入**：库不提供图片选择入口。本工程用 `ActivityResultContracts.GetContent()` 取 Uri，按屏幕上限采样解码为 Bitmap 后载入源 ImageView，并按版本申请图片读取权限。
4. **存相册**：库只回调渲染 Bitmap（`saveAsBitmap`）。本工程负责落盘：Android 10+ 用 MediaStore 写入 `Pictures/Huatu`；旧版写公共目录并 `MediaScannerConnection` 扫描入库。
5. **空白画布**：库在无源图时不提供默认画布。本工程启动时生成一张与屏幕等大的白色 Bitmap 作为源图，保证直接可标注。

### 未实现的能力

- **多选**：库为单选视图模型，复制 / 删除 / 缩放均作用于当前选中对象；本工程未实现多选批量操作。
- 滤镜、表情、贴纸市场、网络图片搜索等库内 / 额外能力均未启用。

## 许可

- 本工程自身源码采用 **CC0 1.0 公共领域**（可商用，详见 `LICENSE`）。
- 第三方库 PhotoEditor 由 Burhanuddin Rashid 于 2022 年发布，采用 **MIT 许可证**，归属与全文见 `THIRD_PARTY_NOTICES.md`。
