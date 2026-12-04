package com.fkdeepal.tools.ext.utils

import android.content.Context
import android.hardware.display.DisplayManager
import com.fkdeepal.tools.ext.AmapFloatManager
import timber.log.Timber

/**
 * HUD 元素位置/尺寸的可视化调整（"投屏区域"）。
 *
 * 思路：悬浮窗整体挪动 = 改 WindowManager.LayoutParams 的 x/y；
 * 窗内某个元素挪动 = 改该 View 的 translationX/translationY。
 * 所以这里只要把 {元素名 -> (x, y)} 存进 SharedPreferences，
 * AmapFloatManager 创建悬浮窗时读出来套上去，就能做到"拖完 HUD 实时更新"。
 */
object HudLayoutConfig {

    private const val PREF = "hud_layout"
    private const val SEP = ","

    /** 可拖动的元素：key 与 float_hud_navi_info.xml 里的 id 对应 */
    const val KEY_ROOT = "root"            // 整个悬浮窗
    const val KEY_LANES = "lanes"          // 车道箭头行
    const val KEY_TURN_ICON = "turn_icon"  // 转向图标
    const val KEY_DISTANCE = "distance"    // 距离+路名
    const val KEY_BOTTOM = "bottom"        // 底部时间/里程/到达

    val ALL_KEYS = listOf(KEY_ROOT, KEY_LANES, KEY_TURN_ICON, KEY_DISTANCE, KEY_BOTTOM)

    fun label(key: String): String = when (key) {
        KEY_ROOT -> "整个 HUD 区域"
        KEY_LANES -> "车道箭头"
        KEY_TURN_ICON -> "转向图标"
        KEY_DISTANCE -> "距离/道路名"
        KEY_BOTTOM -> "时间/里程/到达"
        else -> key
    }

    /** @return Offset(x, y)，默认 (0,0) */
    data class Offset(val x: Int, val y: Int)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun getOffset(context: Context, key: String): Offset {
        val raw = prefs(context).getString(key, null) ?: return Offset(0, 0)
        val parts = raw.split(SEP)
        if (parts.size != 2) return Offset(0, 0)
        val x = parts[0].trim().toIntOrNull() ?: 0
        val y = parts[1].trim().toIntOrNull() ?: 0
        return Offset(x, y)
    }

    fun setOffset(context: Context, key: String, x: Int, y: Int) {
        prefs(context).edit().putString(key, "$x$SEP$y").apply()
        Timber.tag("HudLayoutConfig").i("元素 $key 位置更新为 ($x, $y)")
    }

    fun reset(context: Context, key: String) {
        prefs(context).edit().remove(key).apply()
    }

    fun resetAll(context: Context) {
        prefs(context).edit().clear().apply()
    }

    /** 保存后立刻把新位置应用到正在显示的悬浮窗 */
    fun applyToHud() {
        runCatching { AmapFloatManager.applyLayoutOffsets() }
            .onFailure { Timber.e(it, "应用 HUD 位置失败") }
    }

    // ========== 元素可见性 / 缩放 ==========

    /** 缩放键后缀：系数，默认 1.0（100%），范围 0.5~2.0 */
    private fun scaleKey(key: String) = "${key}_scale"

    /** 可见性键后缀：默认显示 true */
    private fun visibleKey(key: String) = "${key}_visible"

    fun getScale(context: Context, key: String): Float =
        prefs(context).getFloat(scaleKey(key), 1f).coerceIn(0.5f, 2f)

    fun setScale(context: Context, key: String, scale: Float) {
        prefs(context).edit().putFloat(scaleKey(key), scale.coerceIn(0.5f, 2f)).apply()
    }

    fun isVisible(context: Context, key: String): Boolean =
        prefs(context).getBoolean(visibleKey(key), true)

    fun setVisible(context: Context, key: String, visible: Boolean) {
        prefs(context).edit().putBoolean(visibleKey(key), visible).apply()
    }

    // ========== HUD 区域尺寸 ==========
    private const val KEY_AREA_W = "area_width"
    private const val KEY_AREA_H = "area_height"

    fun getAreaWidth(context: Context): Int = prefs(context).getInt(KEY_AREA_W, 840)
    fun getAreaHeight(context: Context): Int = prefs(context).getInt(KEY_AREA_H, 640)

    fun setAreaSize(context: Context, width: Int, height: Int) {
        prefs(context).edit().putInt(KEY_AREA_W, width).putInt(KEY_AREA_H, height).apply()
    }

    /**
     * 解析当前投屏目标屏的真实分辨率（宽、高）。
     * 1) 设置里手动选的 displayId；
     * 2) 没选但正在投屏时，用当前正在投的那块屏；
     * 3) 都没有则返回 null（调用方应提示"先选择投屏屏幕ID"，不要臆造分辨率）。
     */
    fun resolveScreenSize(context: Context): Pair<Int, Int>? {
        val manager = runCatching {
            context.getSystemService(DisplayManager::class.java)
        }.getOrNull() ?: return null

        val displays = runCatching { manager.displays.toList() }.getOrDefault(emptyList())
        if (displays.isEmpty()) return null

        val savedId = runCatching {
            com.fkdeepal.tools.ext.manager.UserDataManager.getHudDisplayId()
        }.getOrNull()
        // 没手动选时，用正在投屏的那块屏
        val castingId = runCatching { AmapFloatManager.castingDisplayId }.getOrNull()

        val target = savedId?.let { id -> displays.firstOrNull { it.displayId == id } }
            ?: castingId?.let { id -> displays.firstOrNull { it.displayId == id } }
            ?: return null

        return runCatching {
            val metrics = android.util.DisplayMetrics()
            target.getMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }.getOrNull()
    }

    /** 悬浮窗宽度（px，未缩放） */
    const val WINDOW_WIDTH = 275f

    /** 悬浮窗里车道行以外的高度兜底值：转向块 60 + 底部行 24，测不到真实布局时用 */
    const val WINDOW_HEIGHT_BASE = 84f

    private var cachedIconSize = -1
    private var cachedWindowHeight = 0f

    /**
     * 悬浮窗高度（px，未缩放）：实测 [float_hud_navi_info] 在宽度 275 下的真实高度，
     * 这样车道行（随图标尺寸变）和底部行都不会被窗口裁掉，画布也和 HUD 一致。
     */
    fun windowHeight(context: Context): Float {
        val iconSize = PreferenceUtils.getLandIconSize(context)
        if (iconSize == cachedIconSize && cachedWindowHeight > 0f) return cachedWindowHeight

        val measured = runCatching {
            val b = com.fkdeepal.tools.ext.databinding.FloatHudNaviInfoBinding.inflate(
                android.view.LayoutInflater.from(context)
            )
            b.rvDriverWay.layoutParams?.let { lp ->
                lp.height = iconSize
                b.rvDriverWay.layoutParams = lp
            }
            b.root.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(
                    WINDOW_WIDTH.toInt(), android.view.View.MeasureSpec.EXACTLY
                ),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
            )
            b.root.measuredHeight
        }.getOrDefault(0)

        cachedIconSize = iconSize
        cachedWindowHeight =
            if (measured > 0) measured.toFloat() else WINDOW_HEIGHT_BASE + iconSize
        Timber.d("HUD 窗口高度实测=${cachedWindowHeight} iconSize=$iconSize")
        return cachedWindowHeight
    }

    /** 图标尺寸/布局变化后丢弃高度缓存 */
    fun invalidateWindowHeight() {
        cachedIconSize = -1
        cachedWindowHeight = 0f
    }
}
