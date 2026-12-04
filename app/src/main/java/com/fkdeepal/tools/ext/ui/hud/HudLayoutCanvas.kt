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
import com.fkdeepal.tools.ext.utils.PreferenceUtils

/**
 * “投屏区域”预览画布（自绘，不依赖嵌套布局，缩放/拖动都不会错位）。
 *
 * 画布铺满整块目标屏（按该屏真实分辨率），并按 HUD 悬浮窗的真实摆放规则作图：
 * 窗口 gravity = RIGHT|BOTTOM，右/下边距来自 [HudLayoutConfig] 里保存的 root 偏移，
 * 窗内各元素按 float_hud_navi_info.xml 的布局位置 + 各自偏移/缩放绘制。
 * 因此画布上的位置就是 HUD 上的真实位置。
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
    private var areaH = 480

    /** 是否已有明确的目标屏（没有就只画提示，不臆造坐标） */
    private var hasTarget = true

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

    private val paintBoard = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintRoot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintBlock = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintSelected = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintText = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintGrid = Paint(Paint.ANTI_ALIAS_FLAG)

    /** 每个块在**窗口内**的布局位置与大小（与 float_hud_navi_info.xml 对应） */
    private data class Block(
        val key: String,
        val label: String,
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float
    )

    /** 车道行高度取图标尺寸，其余跟随 xml */
    private fun baseBlocks(): List<Block> {
        val iconSize = PreferenceUtils.getLandIconSize(context).toFloat()
        val rowTop = iconSize          // 车道行下面是 60px 高的导航块
        val bottomTop = iconSize + 60f // 再下面是 24px 的底部行
        return listOf(
            Block(HudLayoutConfig.KEY_LANES, "车道箭头", 0f, 0f, HudLayoutConfig.WINDOW_WIDTH, iconSize),
            Block(HudLayoutConfig.KEY_TURN_ICON, "转向图标", 0f, rowTop, 60f, 60f),
            // 导航块有 20px 右内边距：转向图标 60 + 距离块 195 = 275
            Block(HudLayoutConfig.KEY_DISTANCE, "距离 / 道路名", 60f, rowTop, HudLayoutConfig.WINDOW_WIDTH - 80f, 60f),
            Block(HudLayoutConfig.KEY_BOTTOM, "时间 / 里程 / 到达", 0f, bottomTop, HudLayoutConfig.WINDOW_WIDTH, 24f)
        )
    }

    private var draggingKey: String? = null
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    /** 拖动 root 时记录窗口初始左/上位置（HUD 像素） */
    private var rootStartLeft = 0f
    private var rootStartTop = 0f

    init {
        paintBoard.color = Color.parseColor("#101418")
        paintRoot.color = Color.parseColor("#2EFFFFFF") // 整个 HUD 区域：淡白色块
        paintRoot.style = Paint.Style.FILL

        paintBlock.color = Color.parseColor("#44FFFFFF")
        paintBlock.style = Paint.Style.FILL

        paintSelected.color = Color.parseColor("#5534A853")
        paintSelected.style = Paint.Style.FILL

        paintGrid.color = Color.parseColor("#22FFFFFF")
        paintGrid.strokeWidth = 1f
        paintGrid.style = Paint.Style.STROKE

        paintText.color = Color.WHITE
        paintText.textSize = 26f
    }

    fun setArea(areaW: Int, areaH: Int, hasTarget: Boolean = true) {
        this.areaW = areaW.coerceAtLeast(1)
        this.areaH = areaH.coerceAtLeast(1)
        this.hasTarget = hasTarget
        recalcBoard()
        invalidate()
    }

    fun refresh() {
        invalidate()
    }

    /** HUD 坐标 → 屏幕坐标 */
    private fun toScreenX(hudX: Float) = board.left + hudX * scale
    private fun toScreenY(hudY: Float) = board.top + hudY * scale

    /** 窗口缩放系数 */
    private fun rootScale(): Float = HudLayoutConfig.getScale(context, HudLayoutConfig.KEY_ROOT)

    /** 窗口在屏幕上的尺寸（HUD 像素，含缩放） */
    private fun windowSize(): Pair<Float, Float> {
        val s = rootScale()
        return (HudLayoutConfig.WINDOW_WIDTH * s) to (HudLayoutConfig.windowHeight(context) * s)
    }

    /** 窗口左上角在屏幕上的位置（HUD 像素）：gravity=RIGHT|BOTTOM + root 偏移 */
    private fun windowOrigin(): Pair<Float, Float> {
        val o = HudLayoutConfig.getOffset(context, HudLayoutConfig.KEY_ROOT)
        val (w, h) = windowSize()
        val left = (areaW - w - o.x).coerceIn(0f, (areaW - w).coerceAtLeast(0f))
        val top = (areaH - h - o.y).coerceIn(0f, (areaH - h).coerceAtLeast(0f))
        return left to top
    }

    /** 整个 HUD 区域（窗口）在屏幕上的矩形 */
    private fun rootRect(): RectF {
        val (left, top) = windowOrigin()
        val (w, h) = windowSize()
        return RectF(toScreenX(left), toScreenY(top), toScreenX(left + w), toScreenY(top + h))
    }

    /** 某元素在屏幕上的矩形（窗口原点 + 布局位置 + 偏移 + 自身缩放，中心为锚点） */
    private fun rectOf(b: Block): RectF {
        val rs = rootScale()
        val es = HudLayoutConfig.getScale(context, b.key)
        val o = HudLayoutConfig.getOffset(context, b.key)
        val (winLeft, winTop) = windowOrigin()

        val cxHud = winLeft + (b.left + b.width / 2f + o.x) * rs
        val cyHud = winTop + (b.top + b.height / 2f + o.y) * rs
        val halfW = b.width / 2f * rs * es
        val halfH = b.height / 2f * rs * es

        return RectF(
            toScreenX(cxHud - halfW), toScreenY(cyHud - halfH),
            toScreenX(cxHud + halfW), toScreenY(cyHud + halfH)
        )
    }

    /** 元素允许的偏移范围（保证元素始终留在窗口内，不会滑出 HUD 区域） */
    private fun offsetRange(b: Block): IntArray {
        val es = HudLayoutConfig.getScale(context, b.key)
        val winW = HudLayoutConfig.WINDOW_WIDTH
        val winH = HudLayoutConfig.windowHeight(context)

        // 元素未加偏移时的左/上边（考虑自身缩放以中心为锚点）
        val baseLeft = b.left + b.width / 2f - b.width * es / 2f
        val baseTop = b.top + b.height / 2f - b.height * es / 2f

        val minX = (-baseLeft).toInt()
        val maxX = (winW - b.width * es - baseLeft).toInt()
        val minY = (-baseTop).toInt()
        val maxY = (winH - b.height * es - baseTop).toInt()
        return intArrayOf(minX, maxX, minY, maxY)
    }

    /** 把某个元素的偏移夹到"不出屏 / 不出窗口"的范围（微调按钮、拖动共用） */
    fun clampOffset(key: String, x: Int, y: Int): Pair<Int, Int> {
        if (key == HudLayoutConfig.KEY_ROOT) {
            val (w, h) = windowSize()
            val maxX = (areaW - w).toInt().coerceAtLeast(0)
            val maxY = (areaH - h).toInt().coerceAtLeast(0)
            return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
        }
        val block = baseBlocks().firstOrNull { it.key == key } ?: return x to y
        val range = offsetRange(block)
        return x.coerceIn(range[0], range[1]) to y.coerceIn(range[2], range[3])
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recalcBoard()
    }

    /** 按当前控件尺寸与屏幕分辨率重算等比画板 */
    private fun recalcBoard() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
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
        canvas.drawColor(paintBoard.color)

        if (!hasTarget) {
            paintText.textAlign = Paint.Align.CENTER
            paintText.color = Color.parseColor("#FFB0B7C3")
            paintText.textSize = 30f
            canvas.drawText("请先选择投屏屏幕ID", board.centerX(), board.centerY() - 12f, paintText)
            paintText.textSize = 24f
            canvas.drawText("设置 → 投屏屏幕ID，或先启动一次投屏", board.centerX(), board.centerY() + 34f, paintText)
            paintText.textSize = 26f
            return
        }

        // 屏幕边框 + 网格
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

        // 整个 HUD 区域：淡白色块（真实位置）
        if (HudLayoutConfig.isVisible(context, HudLayoutConfig.KEY_ROOT)) {
            val root = rootRect()
            canvas.drawRect(root, paintRoot)
            paintGrid.color = if (HudLayoutConfig.KEY_ROOT == selectedKey)
                Color.parseColor("#FF34A853") else Color.parseColor("#88FFFFFF")
            paintGrid.strokeWidth = if (HudLayoutConfig.KEY_ROOT == selectedKey) 3f else 1.5f
            canvas.drawRect(root, paintGrid)
            paintText.textAlign = Paint.Align.CENTER
            paintText.color = Color.WHITE
            val cy = root.centerY() - (paintText.ascent() + paintText.descent()) / 2f
            canvas.drawText(HudLayoutConfig.label(HudLayoutConfig.KEY_ROOT), root.centerX(), cy, paintText)
        }

        // 各元素（已隐藏的不画；选中的最后画，保证在最上层）
        val blocks = baseBlocks()
        blocks.filter { it.key != selectedKey }.forEach { b ->
            if (HudLayoutConfig.isVisible(context, b.key)) drawBlock(canvas, b)
        }
        blocks.firstOrNull { it.key == selectedKey }?.let { b ->
            if (HudLayoutConfig.isVisible(context, b.key)) drawBlock(canvas, b)
        }

        // 尺寸提示
        paintText.textAlign = Paint.Align.LEFT
        paintText.color = Color.parseColor("#AAAAAA")
        paintText.textSize = 22f
        canvas.drawText("屏幕 ${areaW}x${areaH}   缩放 ${String.format("%.2f", scale)}x",
            board.left, board.top - 10f, paintText)
        paintText.textSize = 26f
    }

    private fun drawBlock(canvas: Canvas, b: Block) {
        val r = rectOf(b)
        val selected = b.key == selectedKey
        canvas.drawRect(r, if (selected) paintSelected else paintBlock)

        paintGrid.color = if (selected) Color.parseColor("#FF34A853") else Color.parseColor("#88FFFFFF")
        paintGrid.strokeWidth = if (selected) 3f else 1.5f
        canvas.drawRect(r, paintGrid)

        paintText.textAlign = Paint.Align.CENTER
        paintText.color = Color.WHITE
        val cy = r.centerY() - (paintText.ascent() + paintText.descent()) / 2f
        canvas.drawText(b.label, r.centerX(), cy, paintText)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!hasTarget) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                val hit = keyAt(event.x, event.y)
                if (hit != null) {
                    selectedKey = hit
                    draggingKey = hit
                    val o = HudLayoutConfig.getOffset(context, hit)
                    startX = o.x
                    startY = o.y
                } else {
                    // 点空白 = 拖动整个 HUD 区域
                    selectedKey = HudLayoutConfig.KEY_ROOT
                    draggingKey = HudLayoutConfig.KEY_ROOT
                    val o = HudLayoutConfig.getOffset(context, HudLayoutConfig.KEY_ROOT)
                    startX = o.x
                    startY = o.y
                    val (left, top) = windowOrigin()
                    rootStartLeft = left
                    rootStartTop = top
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val key = draggingKey ?: return true
                val dxHud = (event.rawX - downRawX) / scale
                val dyHud = (event.rawY - downRawY) / scale

                if (key == HudLayoutConfig.KEY_ROOT) {
                    // 窗口：向右/下拖 = 边距变小（gravity RIGHT|BOTTOM）
                    val (w, h) = windowSize()
                    val maxLeft = (areaW - w).coerceAtLeast(0f)
                    val maxTop = (areaH - h).coerceAtLeast(0f)
                    val newLeft = (rootStartLeft + dxHud).coerceIn(0f, maxLeft)
                    val newTop = (rootStartTop + dyHud).coerceIn(0f, maxTop)
                    val nx = (areaW - w - newLeft).toInt()
                    val ny = (areaH - h - newTop).toInt()
                    HudLayoutConfig.setOffset(context, key, nx, ny)
                    onElementMoved?.invoke(key, nx, ny)
                } else {
                    val block = baseBlocks().firstOrNull { it.key == key } ?: return true
                    val range = offsetRange(block)
                    // 拖动像素按窗口缩放折算
                    val rs = rootScale()
                    val nx = (startX + (dxHud / rs).toInt()).coerceIn(range[0], range[1])
                    val ny = (startY + (dyHud / rs).toInt()).coerceIn(range[2], range[3])
                    HudLayoutConfig.setOffset(context, key, nx, ny)
                    onElementMoved?.invoke(key, nx, ny)
                }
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

    /**
     * 命中测试：先判断当前选中块（避免被上层块挡住导致选不中），
     * 否则取最上层（后画的在上层）。已隐藏的块不可点。
     */
    private fun keyAt(x: Float, y: Float): String? {
        val blocks = baseBlocks().filter { HudLayoutConfig.isVisible(context, it.key) }

        if (selectedKey != HudLayoutConfig.KEY_ROOT) {
            blocks.firstOrNull { it.key == selectedKey && rectOf(it).contains(x, y) }
                ?.let { return it.key }
        }

        return blocks.asReversed().firstOrNull { rectOf(it).contains(x, y) }?.key
    }
}
