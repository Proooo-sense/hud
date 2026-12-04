package com.fkdeepal.tools.ext.ui.hud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.fkdeepal.tools.ext.utils.HudLayoutConfig

/**
 * “投屏区域”预览画布（自绘，不依赖嵌套布局，缩放/拖动都不会错位）。
 *
 * 画布按 HUD 真实分辨率（默认 840x640）等比缩放，画的就是 HUD 上那几块：
 * 车道箭头 / 转向图标 / 距离·路名 / 底部行。
 * 按住某个块拖动 → 更新偏移 → 回调 [onElementMoved] → HUD 实时跟随。
 */
class HudLayoutCanvas @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** 拖动回调：(元素 key, 新 x, 新 y) */
    var onElementMoved: ((key: String, x: Int, y: Int) -> Unit)? = null

    /** 选中元素变化回调 */
    var onSelectionChanged: ((key: String) -> Unit)? = null

    private var areaW = 840
    private var areaH = 640

    /** 画布在屏幕上的绘制区域（等比居中） */
    private val board = RectF()

    /** HUD 像素 → 屏幕像素 的比例 */
    private var scale = 1f

    var selectedKey: String = HudLayoutConfig.KEY_ROOT
        set(value) {
            if (field != value) {
                field = value
                onSelectionChanged?.invoke(value)
                invalidate()
            }
        }

    private val paintBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintBlock = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintSelected = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintText = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintGrid = Paint(Paint.ANTI_ALIAS_FLAG)

    /** 每个块在 HUD 坐标系里的初始位置与大小（与 float_hud_navi_info.xml 对应） */
    private data class Block(
        val key: String,
        val label: String,
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float
    )

    private val baseBlocks = listOf(
        // HUD 悬浮窗整体宽 275px，车道行高跟随图标尺寸
        Block(HudLayoutConfig.KEY_LANES, "车道箭头", 0f, 0f, 275f, 55f),
        Block(HudLayoutConfig.KEY_TURN_ICON, "转向图标", 0f, 55f, 60f, 60f),
        Block(HudLayoutConfig.KEY_DISTANCE, "距离 / 道路名", 60f, 55f, 215f, 60f),
        Block(HudLayoutConfig.KEY_BOTTOM, "时间 / 里程 / 到达", 0f, 115f, 275f, 24f)
    )

    private var draggingKey: String? = null
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0

    init {
        paintBg.color = Color.parseColor("#101418")
        paintBlock.color = Color.parseColor("#33FFFFFF")
        paintBlock.style = Paint.Style.FILL

        paintSelected.color = Color.parseColor("#5534A853")
        paintSelected.style = Paint.Style.FILL

        paintGrid.color = Color.parseColor("#22FFFFFF")
        paintGrid.strokeWidth = 1f
        paintGrid.style = Paint.Style.STROKE

        paintText.color = Color.WHITE
        paintText.textSize = 26f
    }

    fun setArea(areaW: Int, areaH: Int) {
        this.areaW = areaW
        this.areaH = areaH
        requestLayout()
        invalidate()
    }

    fun refresh() {
        invalidate()
    }

    /** HUD 坐标 → 屏幕坐标 */
    private fun toScreenX(hudX: Float) = board.left + hudX * scale
    private fun toScreenY(hudY: Float) = board.top + hudY * scale

    /** 每块在屏幕上的矩形（含保存的偏移） */
    private fun rectOf(b: Block): RectF {
        val o = HudLayoutConfig.getOffset(context, b.key)
        val l = toScreenX(b.left + o.x)
        val t = toScreenY(b.top + o.y)
        return RectF(l, t, l + b.width * scale, t + b.height * scale)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pad = 24f
        val availW = (w - pad * 2).coerceAtLeast(1f)
        val availH = (h - pad * 2).coerceAtLeast(1f)
        scale = minOf(availW / areaW, availH / areaH)
        val bw = areaW * scale
        val bh = areaH * scale
        val left = (w - bw) / 2f
        val top = (h - bh) / 2f
        board.set(left, top, left + bw, top + bh)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // 背景
        canvas.drawColor(paintBg.color)

        // HUD 区域边框 + 网格
        paintGrid.color = Color.parseColor("#55FFFFFF")
        canvas.drawRect(board, paintGrid)

        paintGrid.color = Color.parseColor("#18FFFFFF")
        val step = 100f
        var gx = 0f
        while (gx <= areaW) {
            val sx = toScreenX(gx)
            canvas.drawLine(sx, board.top, sx, board.bottom, paintGrid)
            gx += step
        }
        var gy = 0f
        while (gy <= areaH) {
            val sy = toScreenY(gy)
            canvas.drawLine(board.left, sy, board.right, sy, paintGrid)
            gy += step
        }

        // 各块
        baseBlocks.forEach { b ->
            val r = rectOf(b)
            canvas.drawRect(r, if (b.key == selectedKey) paintSelected else paintBlock)

            paintGrid.color = if (b.key == selectedKey)
                Color.parseColor("#FF34A853") else Color.parseColor("#88FFFFFF")
            paintGrid.strokeWidth = if (b.key == selectedKey) 3f else 1.5f
            canvas.drawRect(r, paintGrid)

            // 文字居中
            paintText.textAlign = Paint.Align.CENTER
            paintText.color = Color.WHITE
            val cy = r.centerY() - (paintText.ascent() + paintText.descent()) / 2f
            if (r.width() > paintText.measureText(b.label) * 1.05f) {
                canvas.drawText(b.label, r.centerX(), cy, paintText)
            } else {
                canvas.drawText(b.label, r.centerX(), cy, paintText)
            }
        }

        // 尺寸提示
        paintText.textAlign = Paint.Align.LEFT
        paintText.color = Color.parseColor("#AAAAAA")
        paintText.textSize = 22f
        canvas.drawText("HUD ${areaW}x${areaH}   缩放 ${String.format("%.2f", scale)}x",
            board.left, board.top - 10f, paintText)
        paintText.textSize = 26f
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val key = keyAt(event.x, event.y)
                if (key != null) {
                    selectedKey = key
                    draggingKey = key
                    downRawX = event.rawX
                    downRawY = event.rawY
                    val o = HudLayoutConfig.getOffset(context, key)
                    startX = o.x
                    startY = o.y
                } else {
                    // 点空白 = 整个 HUD 区域
                    selectedKey = HudLayoutConfig.KEY_ROOT
                    draggingKey = HudLayoutConfig.KEY_ROOT
                    downRawX = event.rawX
                    downRawY = event.rawY
                    val o = HudLayoutConfig.getOffset(context, HudLayoutConfig.KEY_ROOT)
                    startX = o.x
                    startY = o.y
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val key = draggingKey ?: return true
                // 屏幕像素 → HUD 像素；偏移量做边界约束，避免拖出视野后找不回来
                val dx = ((event.rawX - downRawX) / scale).toInt()
                val dy = ((event.rawY - downRawY) / scale).toInt()
                val maxX = areaW.toInt()
                val maxY = areaH.toInt()
                val nx = (startX + dx).coerceIn(-maxX, maxX)
                val ny = (startY + dy).coerceIn(-maxY, maxY)
                HudLayoutConfig.setOffset(context, key, nx, ny)
                onElementMoved?.invoke(key, nx, ny)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val key = draggingKey
                if (key != null) {
                    val o = HudLayoutConfig.getOffset(context, key)
                    onElementMoved?.invoke(key, o.x, o.y)
                }
                draggingKey = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun keyAt(x: Float, y: Float): String? {
        // 倒序 = 后画的在上层
        return baseBlocks.asReversed().firstOrNull { rectOf(it).contains(x, y) }?.key
    }
}
