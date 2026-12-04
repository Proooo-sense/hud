package com.fkdeepal.tools.ext.utils

import android.content.Context
import android.graphics.Canvas
import android.graphics.Picture
import android.graphics.drawable.PictureDrawable
import com.caverock.androidsvg.SVG
import timber.log.Timber
import java.io.InputStream
import kotlin.math.abs

object SvgLoader {
    private const val TAG = "SvgLoader"
    private val cache = mutableMapOf<String, PictureDrawable>()
    private val colorManager by lazy { ColorPreferenceManager.getInstance(AppUtils.appContext) }
    
    /**
     * 从 res/raw 加载 SVG 文件
     */
    fun loadSvgFromResources(context: Context, resourceName: String): PictureDrawable? {
        // 检查缓存
        cache[resourceName]?.let {
            Timber.tag(TAG).d("从缓存加载 SVG: $resourceName")
            return it
        }
        
        var inputStream: InputStream? = null
        return try {
            Timber.tag(TAG).d("开始加载 SVG: $resourceName")
            
            // 从 res/raw 读取 SVG 文件（修改这里：drawable -> raw）
            val resourceId = context.resources.getIdentifier(resourceName, "raw", context.packageName)
            if (resourceId == 0) {
                Timber.tag(TAG).e("找不到资源: $resourceName")
                return null
            }
            
            inputStream = context.resources.openRawResource(resourceId)
            
            // 添加调试：检查实际读取的内容
            val rawContent = inputStream.bufferedReader().use { it.readText() }
            Timber.tag(TAG).d("实际读取的文件内容大小: ${rawContent.length} 字符")
            Timber.tag(TAG).d("文件开头: ${rawContent.take(100)}")
            
            // 重新创建输入流进行解析
            inputStream.close()
            inputStream = context.resources.openRawResource(resourceId)
            
            val svgContent = replaceColorReferences(inputStream)
            val svg = SVG.getFromString(svgContent)
            
            // 渲染设置
            svg.setDocumentWidth("100%")
            svg.setDocumentHeight("100%")
            
            val picture = svg.renderToPicture()
            
            if (picture.width <= 0 || picture.height <= 0) {
                Timber.tag(TAG).w("SVG 渲染尺寸异常: ${picture.width}x${picture.height}")
                return null
            }

            // 只有车道图标（ic_land_xx）参与横向对齐；其它图标（如 ic_hud_sou_xx）原样返回，
            // 对齐依据是"实际渲染出来的像素"，不依赖预计算边界表。
            val centered = if (resourceName.startsWith("ic_land_")) {
                centerContent(picture, resourceName.removePrefix("ic_land_"))
            } else {
                picture
            }

            val drawable = PictureDrawable(centered)
            
            // 加入缓存
            cache[resourceName] = drawable
            
            Timber.tag(TAG).d("成功加载 SVG: $resourceName, 尺寸: ${picture.width}x${picture.height}")
            drawable
            
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "加载 SVG 失败: $resourceName - ${e.message}")
            null
        } finally {
            try {
                inputStream?.close()
            } catch (e: Exception) {
                Timber.tag(TAG).w("关闭输入流失败: ${e.message}")
            }
        }
    }
    
    /**
     * 直行箭头（也是绝大多数图标）的图形中心都落在 x≈27.7，所以以它作为统一基准：
     * 只有图形中心与这个基准差得明显的图标才横向平移，让"每个格子里的箭头视觉中心"一致，
     * 间距才会像两支直行箭头那样均匀。
     */
    private const val NORMAL_CONTENT_CX = 27.7f

    /** 与基准相差超过这个量（viewBox 单位）才修正，差得少的（<5）保持原样，避免无谓改动 */
    private const val CX_TOLERANCE = 5f

    /** 未识别编号时用的兜底大图标，不参与修正 */
    private const val FALLBACK_ICON = "89"

    /** 图标设计画布宽度（viewBox 单位） */
    private const val VIEWBOX_W = 40f

    /**
     * 横向对齐到直行箭头的图形中心，**以实际渲染像素为准**测图形位置（不再依赖预计算边界表）。
     *
     * 做法：把已渲染好的 Picture 画进一张同尺寸的小位图，扫描非透明像素求出真实图形的左右边界，
     * 再把同一支图形在原尺寸的新画布上重绘一次、只做水平平移。纵向一律不动，不做任何裁剪。
     * 平移量夹紧在"平移后仍完整落在画布内"的区间里，所以修正本身不会切掉任何笔画。
     */
    private fun centerContent(picture: Picture, iconNumber: String): Picture {
        if (iconNumber == FALLBACK_ICON) return picture
        val w = picture.width
        val h = picture.height
        if (w <= 0 || h <= 0) return picture
        val unit = w / VIEWBOX_W

        // 1) 真实渲染一遍，量出图形左右边界
        val left: Int
        val right: Int
        try {
            val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawPicture(picture)
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            bmp.recycle()

            var minX = -1
            var maxX = -1
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val alpha = (pixels[y * w + x] ushr 24) and 0xFF
                    if (alpha > 20) {
                        if (minX < 0 || x < minX) minX = x
                        if (x > maxX) maxX = x
                    }
                }
            }
            if (minX < 0 || maxX <= minX) return picture
            left = minX
            right = maxX
        } catch (t: Throwable) {
            Timber.tag(TAG).w(t, "图标 $iconNumber 像素测量失败，使用原图")
            return picture
        }

        // 2) 算出需要平移多少，才能让图形中心落在直行箭头的中心上
        val realCX = (left + right + 1) / 2f
        val targetCX = NORMAL_CONTENT_CX * unit
        val dx = targetCX - realCX
        if (abs(dx) < CX_TOLERANCE * unit) {
            return picture
        }

        // 3) 夹紧：平移后左右边界必须仍在 0~w 内，否则不做
        val minDx = -left.toFloat()
        val maxDx = (w - 1 - right).toFloat()
        if (minDx > maxDx) return picture
        val safeDx = dx.coerceIn(minDx, maxDx)
        if (abs(safeDx) < 1f) return picture

        Timber.tag(TAG).i(
            "图标 $iconNumber 实测图形 x=$left~$right(中心$realCX)，对齐到直行中心后平移 ${safeDx}px，" +
                "平移后 x=${left + safeDx}~${right + safeDx}（画布 0~${w - 1}）"
        )

        return try {
            val shifted = Picture()
            val canvas: Canvas = shifted.beginRecording(w, h)
            canvas.translate(safeDx, 0f)
            canvas.drawPicture(picture)
            shifted.endRecording()
            shifted
        } catch (t: Throwable) {
            Timber.tag(TAG).w(t, "图标 $iconNumber 横向平移失败，使用原图")
            picture
        }
    }

    /**
     * 替换 SVG 中的颜色引用
     */
    private fun replaceColorReferences(inputStream: InputStream): String {
        val svgContent = inputStream.bufferedReader().use { it.readText() }
        
        // 获取当前颜色值
        val primaryColor = colorToHexString(colorManager.getLandPrimaryColor())
        val secondaryColor = colorToHexString(colorManager.getLandSecondaryColor())
        
        Timber.tag(TAG).d("替换颜色 - 主色: $primaryColor, 次色: $secondaryColor")
        
        // 替换颜色引用
        return svgContent
            .replace("@color/land_arrow_primary", primaryColor)
            .replace("@color/land_arrow_secondary", secondaryColor)
    }
    
    /**
     * 将颜色值转换为 HEX 字符串
     */
    private fun colorToHexString(color: Int): String {
        return String.format("#%06X", 0xFFFFFF and color)
    }
    
    /**
     * 加载车道图标 - 从 res/raw 加载
     */
    fun loadLandIcon(context: Context, iconNumber: String): PictureDrawable? {
        val resourceName = "ic_land_$iconNumber"
        return loadSvgFromResources(context, resourceName)
    }
    
    /**
     * 调试方法：检查SVG文件是否能正常加载
     */
    fun debugLoadLandIcon(context: Context, iconNumber: String): Boolean {
        val resourceName = "ic_land_$iconNumber"
        return try {
            // 修改这里：drawable -> raw
            val resourceId = context.resources.getIdentifier(resourceName, "raw", context.packageName)
            if (resourceId == 0) {
                Timber.tag(TAG).e("调试加载失败: 找不到资源 $resourceName")
                return false
            }
            
            val inputStream = context.resources.openRawResource(resourceId)
            val svgContent = replaceColorReferences(inputStream)
            val svg = SVG.getFromString(svgContent)
            inputStream.close()
            
            val picture = svg.renderToPicture()
            val isValid = picture.width > 0 && picture.height > 0
            
            Timber.tag(TAG).d("调试加载 SVG $resourceName: 有效=$isValid, 尺寸=${picture.width}x${picture.height}")
            isValid
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "调试加载 SVG 失败: $resourceName - ${e.message}")
            false
        }
    }
    
    /**
     * 诊断 raw 中的 SVG 文件
     */
    fun diagnoseSvgLoading(context: Context, resourceName: String) {
        Timber.tag(TAG).i("=== 诊断 raw SVG: $resourceName ===")
        
        try {
            // 修改这里：drawable -> raw
            val resourceId = context.resources.getIdentifier(resourceName, "raw", context.packageName)
            Timber.tag(TAG).d("资源ID: $resourceId")
            
            if (resourceId == 0) {
                Timber.tag(TAG).e("❌ 资源不存在: $resourceName")
                return
            }
            
            // 读取原始文件内容
            val inputStream = context.resources.openRawResource(resourceId)
            val rawContent = inputStream.bufferedReader().use { it.readText() }
            inputStream.close()
            
            Timber.tag(TAG).d("📄 文件大小: ${rawContent.length} 字符")
            Timber.tag(TAG).d("🔍 文件内容开头:\n${rawContent.take(200)}")
            
            // 检查关键特征
            val hasXmlDeclaration = rawContent.startsWith("<?xml")
            val isSvgFormat = rawContent.contains("<svg") && rawContent.contains("</svg>")
            val hasPrimaryColor = rawContent.contains("@color/land_arrow_primary")
            val hasSecondaryColor = rawContent.contains("@color/land_arrow_secondary")
            
            Timber.tag(TAG).d("📊 格式分析:")
            Timber.tag(TAG).d("   - XML声明: $hasXmlDeclaration")
            Timber.tag(TAG).d("   - SVG格式: $isSvgFormat")
            Timber.tag(TAG).d("   - 包含主色引用: $hasPrimaryColor")
            Timber.tag(TAG).d("   - 包含次色引用: $hasSecondaryColor")
            
            // 检查是否有二进制字符
            val binaryChars = rawContent.take(1000).count { it.code < 32 && it !in listOf('\t', '\n', '\r') }
            Timber.tag(TAG).d("🔧 二进制字符数量: $binaryChars")
            
            if (binaryChars > 10) {
                Timber.tag(TAG).e("❌ 文件可能被损坏，包含过多二进制字符")
            }
            
            // 尝试直接解析
            Timber.tag(TAG).d("🧪 测试1: 直接解析原始内容")
            try {
                val svg = SVG.getFromString(rawContent)
                val picture = svg.renderToPicture()
                Timber.tag(TAG).d("   ✅ 直接解析成功 - 尺寸: ${picture.width}x${picture.height}")
            } catch (e: Exception) {
                Timber.tag(TAG).e("   ❌ 直接解析失败: ${e.message}")
            }
            
            // 尝试替换颜色后解析
            Timber.tag(TAG).d("🧪 测试2: 替换颜色后解析")
            try {
                val replacedContent = rawContent
                    .replace("@color/land_arrow_primary", "#808080")
                    .replace("@color/land_arrow_secondary", "#FF0000")
                val svg = SVG.getFromString(replacedContent)
                val picture = svg.renderToPicture()
                Timber.tag(TAG).d("   ✅ 替换颜色后解析成功 - 尺寸: ${picture.width}x${picture.height}")
            } catch (e: Exception) {
                Timber.tag(TAG).e("   ❌ 替换颜色后解析失败: ${e.message}")
            }
            
            // 尝试使用颜色管理器解析
            Timber.tag(TAG).d("🧪 测试3: 使用颜色管理器解析")
            try {
                val inputStream2 = context.resources.openRawResource(resourceId)
                val finalContent = replaceColorReferences(inputStream2)
                inputStream2.close()
                
                val svg = SVG.getFromString(finalContent)
                val picture = svg.renderToPicture()
                Timber.tag(TAG).d("   ✅ 颜色管理器解析成功 - 尺寸: ${picture.width}x${picture.height}")
            } catch (e: Exception) {
                Timber.tag(TAG).e("   ❌ 颜色管理器解析失败: ${e.message}")
            }
            
            // 尝试修复常见问题
            Timber.tag(TAG).d("🧪 测试4: 尝试修复解析")
            try {
                // 移除可能的 BOM 字符
                val cleanedContent = rawContent.trim().removePrefix("\uFEFF")
                val svg = SVG.getFromString(cleanedContent)
                val picture = svg.renderToPicture()
                Timber.tag(TAG).d("   ✅ 修复后解析成功 - 尺寸: ${picture.width}x${picture.height}")
            } catch (e: Exception) {
                Timber.tag(TAG).e("   ❌ 修复后解析失败: ${e.message}")
            }
            
            Timber.tag(TAG).i("=== 诊断完成: $resourceName ===")
            
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "诊断失败: ${e.message}")
        }
    }
    
    /**
     * 批量检查 SVG 文件是否存在
     */
    fun checkSvgFilesExist(context: Context): List<String> {
        val existingFiles = mutableListOf<String>()
        val missingFiles = mutableListOf<String>()
        
        // 检查 ic_land_0 到 ic_land_83
        for (i in 0..83) {
            val resourceName = "ic_land_$i"
            if (isSvgFileExists(context, resourceName)) {
                existingFiles.add(resourceName)
            } else {
                missingFiles.add(resourceName)
            }
        }
        
        // 检查 ic_land_89
        val land89File = "ic_land_89"
        if (isSvgFileExists(context, land89File)) {
            existingFiles.add(land89File)
        } else {
            missingFiles.add(land89File)
        }
        
        Timber.tag(TAG).d("SVG 文件检查结果: 存在 ${existingFiles.size} 个, 缺失 ${missingFiles.size} 个")
        if (missingFiles.isNotEmpty()) {
            Timber.tag(TAG).w("缺失的 SVG 文件: $missingFiles")
        }
        
        return existingFiles
    }
    
    /**
     * 检查 SVG 文件是否存在
     */
    private fun isSvgFileExists(context: Context, resourceName: String): Boolean {
        return try {
            // 修改这里：drawable -> raw
            val resourceId = context.resources.getIdentifier(resourceName, "raw", context.packageName)
            resourceId != 0
        } catch (e: Exception) {
            false
        }
    }
    
    /**
     * 获取所有可用的车道图标名称
     */
    fun getAvailableLandIcons(): List<String> {
        return listOf(
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9",
            "10", "11", "12", "13", "14", "15", "16", "17", "18", "19",
            "20", "21", "22", "23", "24", "25", "26", "27", "28", "29",
            "30", "31", "32", "33", "34", "35", "36", "37", "38", "39",
            "40", "41", "42", "43", "44", "45", "46", "47", "48", "49",
            "50", "51", "52", "53", "54", "55", "56", "57", "58", "59",
            "60", "61", "62", "63", "64", "65", "66", "67", "68", "69",
            "70", "71", "72", "73", "74", "75", "76", "77", "78", "79",
            "80", "81", "82", "83", "89"
        )
    }
    
    /**
     * 预加载常用 SVG 文件
     */
    fun preloadCommonSvgs(context: Context) {
        try {
            val commonIcons = listOf("13", "38", "66", "89")
            
            commonIcons.forEach { iconNumber ->
                try {
                    loadLandIcon(context, iconNumber)
                    Timber.tag(TAG).d("预加载 SVG 成功: ic_land_$iconNumber")
                } catch (e: Exception) {
                    Timber.tag(TAG).w("预加载 SVG 失败: ic_land_$iconNumber - ${e.message}")
                }
            }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "预加载 SVG 失败")
        }
    }
    
    /**
     * 清理缓存
     */
    fun clearCache() {
        val cacheSize = cache.size
        cache.clear()
        Timber.tag(TAG).d("清理 SVG 缓存, 清理了 $cacheSize 个缓存项")
    }

    /**
     * 改颜色后调用：清掉按旧颜色渲染的缓存并刷新车道图标。
     * 缓存里存的是渲染好的 PictureDrawable，颜色变了必须重新解析，
     * 否则列表刷新拿到的仍是旧颜色。
     */
    fun refreshAfterColorChange() {
        clearCache()
        Timber.tag(TAG).d("颜色变更，已清空 SVG 缓存等待重新加载")
    }
    
    /**
     * 获取缓存统计信息
     */
    fun getCacheStats(): String {
        return "SVG 缓存: ${cache.size} 个文件"
    }
    
    /**
     * 安全加载 SVG，如果失败返回 null
     */
    fun safeLoadLandIcon(context: Context, iconNumber: String): PictureDrawable? {
        return try {
            loadLandIcon(context, iconNumber)
        } catch (e: Exception) {
            Timber.tag(TAG).w("SVG 加载失败，使用降级处理: ic_land_$iconNumber")
            // 返回默认图标或 null
            null
        }
    }
}
