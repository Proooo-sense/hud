package com.fkdeepal.tools.ext.ui.hud

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.fkdeepal.tools.ext.R
import com.fkdeepal.tools.ext.utils.HudLayoutConfig
import timber.log.Timber

/**
 * "投屏区域"可视化编辑器。
 *
 * 画布按 HUD 实际分辨率（默认 840x640）等比缩放铺满屏幕，
 * 里面的元素就是 HUD 上真实的那几块（车道箭头 / 转向图标 / 距离 / 底部行 / 整个区域）。
 * 拖动某个元素 → 保存偏移 → 立刻调 AmapFloatManager.applyLayoutOffsets() 让 HUD 实时跟着变。
 */
class HudLayoutEditorActivity : AppCompatActivity() {

    private val views = mutableMapOf<String, View>()

    /** 当前选中的元素，默认整个区域 */
    private var selectedKey = HudLayoutConfig.KEY_ROOT

    /** 拖动状态 */
    private var draggingKey: String? = null
    private var downRawX = 0f
    private var downRawY = 0f
    private var startOffsetX = 0
    private var startOffsetY = 0

    private lateinit var tvInfo: TextView
    private lateinit var canvas: View
    private lateinit var layoutElements: LinearLayout

    private var scale = 1f

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_hud_layout_editor)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        tvInfo = findViewById(R.id.tvInfo)
        canvas = findViewById(R.id.layoutCanvas)
        layoutElements = findViewById(R.id.layoutElements)

        views[HudLayoutConfig.KEY_LANES] = findViewById(R.id.labelLanes)
        views[HudLayoutConfig.KEY_TURN_ICON] = findViewById(R.id.labelTurnIcon)
        views[HudLayoutConfig.KEY_DISTANCE] = findViewById(R.id.labelDistance)
        views[HudLayoutConfig.KEY_BOTTOM] = findViewById(R.id.labelBottom)

        // 画布按 HUD 分辨率等比缩放
        canvas.post { setupCanvasScale() }

        views.forEach { (key, view) ->
            // 点击选中
            view.setOnClickListener {
                selectedKey = key
                updateSelection()
                showInfo()
            }
            // 拖动
            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        selectedKey = key
                        updateSelection()
                        draggingKey = key
                        downRawX = event.rawX
                        downRawY = event.rawY
                        val o = HudLayoutConfig.getOffset(this, key)
                        startOffsetX = o.x
                        startOffsetY = o.y
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        if (draggingKey == key) {
                            val dx = ((event.rawX - downRawX) / scale).toInt()
                            val dy = ((event.rawY - downRawY) / scale).toInt()
                            val nx = startOffsetX + dx
                            val ny = startOffsetY + dy
                            HudLayoutConfig.setOffset(this, key, nx, ny)
                            // 实时同步到 HUD
                            HudLayoutConfig.applyToHud()
                            showInfo()
                        }
                        true
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (draggingKey == key) {
                            draggingKey = null
                            HudLayoutConfig.applyToHud()
                        }
                        true
                    }

                    else -> false
                }
            }
        }

        // 整体拖动：点空白处拖
        canvas.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    selectedKey = HudLayoutConfig.KEY_ROOT
                    updateSelection()
                    draggingKey = HudLayoutConfig.KEY_ROOT
                    downRawX = event.rawX
                    downRawY = event.rawY
                    val o = HudLayoutConfig.getOffset(this, HudLayoutConfig.KEY_ROOT)
                    startOffsetX = o.x
                    startOffsetY = o.y
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (draggingKey == HudLayoutConfig.KEY_ROOT) {
                        val dx = ((event.rawX - downRawX) / scale).toInt()
                        val dy = ((event.rawY - downRawY) / scale).toInt()
                        HudLayoutConfig.setOffset(
                            this, HudLayoutConfig.KEY_ROOT,
                            startOffsetX + dx, startOffsetY + dy
                        )
                        HudLayoutConfig.applyToHud()
                        showInfo()
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    draggingKey = null
                    true
                }

                else -> false
            }
        }

        findViewById<Button>(R.id.btnResetSelected).setOnClickListener {
            HudLayoutConfig.reset(this, selectedKey)
            HudLayoutConfig.applyToHud()
            showInfo()
        }

        findViewById<Button>(R.id.btnResetAll).setOnClickListener {
            HudLayoutConfig.resetAll(this)
            HudLayoutConfig.applyToHud()
            showInfo()
        }

        findViewById<Button>(R.id.btnStepUp).setOnClickListener { nudge(0, -1) }
        findViewById<Button>(R.id.btnStepDown).setOnClickListener { nudge(0, 1) }
        findViewById<Button>(R.id.btnStepLeft).setOnClickListener { nudge(-1, 0) }
        findViewById<Button>(R.id.btnStepRight).setOnClickListener { nudge(1, 0) }

        updateSelection()
        showInfo()
        Timber.tag(TAG).i("投屏区域编辑器打开，HUD ${HudLayoutConfig.getAreaWidth(this)}x${HudLayoutConfig.getAreaHeight(this)}")
    }

    /** 画布按 HUD 分辨率等比缩放，保证拖动距离和 HUD 上一致 */
    private fun setupCanvasScale() {
        val areaW = HudLayoutConfig.getAreaWidth(this)
        val areaH = HudLayoutConfig.getAreaHeight(this)
        val availW = canvas.width.takeIf { it > 0 } ?: areaW
        val availH = canvas.height.takeIf { it > 0 } ?: areaH
        scale = minOf(availW.toFloat() / areaW, availH.toFloat() / areaH)
        if (scale <= 0f) scale = 1f

        val lp = canvas.layoutParams
        lp.width = (areaW * scale).toInt()
        lp.height = (areaH * scale).toInt()
        canvas.layoutParams = lp

        // 元素大小同样按比例缩放
        views.forEach { (_, view) ->
            val vlp = view.layoutParams
            if (vlp.width > 0) vlp.width = (vlp.width * scale).toInt()
            if (vlp.height > 0) vlp.height = (vlp.height * scale).toInt()
            view.layoutParams = vlp
        }

        LogScale()
    }

    private fun LogScale() {
        Timber.tag(TAG).d("画布缩放比 = $scale")
    }

    /** 微调 1px */
    private fun nudge(dx: Int, dy: Int) {
        val o = HudLayoutConfig.getOffset(this, selectedKey)
        HudLayoutConfig.setOffset(this, selectedKey, o.x + dx, o.y + dy)
        HudLayoutConfig.applyToHud()
        showInfo()
    }

    /** 选中元素高亮 */
    private fun updateSelection() {
        views.forEach { (key, view) ->
            view.alpha = if (key == selectedKey) 1f else 0.55f
            view.setBackgroundResource(
                if (key == selectedKey) R.drawable.bg_hud_editor_selected
                else R.drawable.bg_hud_editor_normal
            )
        }
    }

    private fun showInfo() {
        val areaW = HudLayoutConfig.getAreaWidth(this)
        val areaH = HudLayoutConfig.getAreaHeight(this)
        val sb = StringBuilder()
        sb.append("画布: ${areaW}x$areaH\n")
        sb.append("当前选中: ${HudLayoutConfig.label(selectedKey)}\n\n")
        HudLayoutConfig.ALL_KEYS.forEach { key ->
            val o = HudLayoutConfig.getOffset(this, key)
            sb.append("${HudLayoutConfig.label(key)}: (${o.x}, ${o.y})\n")
        }
        sb.append("\n拖动元素即可调整；HUD 会实时跟随。")
        tvInfo.text = sb.toString()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onResume() {
        super.onResume()
        HudLayoutConfig.applyToHud()
        showInfo()
    }

    private companion object {
        const val TAG = "HudLayoutEditor"
    }
}
