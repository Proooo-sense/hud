package com.fkdeepal.tools.ext.ui.hud

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.fkdeepal.tools.ext.R
import com.fkdeepal.tools.ext.utils.HudLayoutConfig
import timber.log.Timber

/**
 * "投屏区域"可视化编辑器。
 *
 * 左侧画布按 HUD 真实分辨率（默认 840x640）等比铺满，元素与 HUD 上的一一对应；
 * 拖动即改偏移 → [HudLayoutConfig.applyToHud] 让 HUD 实时跟随。
 * 画布为自绘控件 [HudLayoutCanvas]，不存在嵌套布局被压缩的问题。
 */
class HudLayoutEditorActivity : AppCompatActivity() {

    private lateinit var canvas: HudLayoutCanvas
    private lateinit var tvInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_hud_layout_editor)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        canvas = findViewById(R.id.hudCanvas)
        tvInfo = findViewById(R.id.tvInfo)

        canvas.setArea(
            HudLayoutConfig.getAreaWidth(this),
            HudLayoutConfig.getAreaHeight(this)
        )

        canvas.onSelectionChanged = {
            updateSelectionHint()
            showInfo()
        }

        canvas.onElementMoved = { _, _, _ ->
            // 拖动过程中实时同步到 HUD
            HudLayoutConfig.applyToHud()
            showInfo()
        }

        findViewById<Button>(R.id.btnResetSelected).setOnClickListener {
            HudLayoutConfig.reset(this, canvas.selectedKey)
            HudLayoutConfig.applyToHud()
            canvas.refresh()
            showInfo()
        }

        findViewById<Button>(R.id.btnResetAll).setOnClickListener {
            HudLayoutConfig.resetAll(this)
            HudLayoutConfig.applyToHud()
            canvas.refresh()
            showInfo()
        }

        findViewById<Button>(R.id.btnStepUp).setOnClickListener { nudge(0, -1) }
        findViewById<Button>(R.id.btnStepDown).setOnClickListener { nudge(0, 1) }
        findViewById<Button>(R.id.btnStepLeft).setOnClickListener { nudge(-1, 0) }
        findViewById<Button>(R.id.btnStepRight).setOnClickListener { nudge(1, 0) }

        showInfo()
        Timber.tag(TAG).i(
            "投屏区域编辑器打开，HUD ${HudLayoutConfig.getAreaWidth(this)}x${HudLayoutConfig.getAreaHeight(this)}"
        )
    }

    private fun nudge(dx: Int, dy: Int) {
        val o = HudLayoutConfig.getOffset(this, canvas.selectedKey)
        HudLayoutConfig.setOffset(this, canvas.selectedKey, o.x + dx, o.y + dy)
        HudLayoutConfig.applyToHud()
        canvas.refresh()
        showInfo()
    }

    private fun updateSelectionHint() {
        supportActionBar?.subtitle = "已选：${HudLayoutConfig.label(canvas.selectedKey)}"
    }

    private fun showInfo() {
        val areaW = HudLayoutConfig.getAreaWidth(this)
        val areaH = HudLayoutConfig.getAreaHeight(this)
        val sb = StringBuilder()
        sb.append("HUD 区域: ${areaW} x $areaH\n")
        sb.append("当前选中: ${HudLayoutConfig.label(canvas.selectedKey)}\n\n")
        HudLayoutConfig.ALL_KEYS.forEach { key ->
            val o = HudLayoutConfig.getOffset(this, key)
            val mark = if (key == canvas.selectedKey) "▶ " else "   "
            sb.append("$mark${HudLayoutConfig.label(key)}: (${o.x}, ${o.y})\n")
        }
        sb.append("\n按住画布里的方块直接拖动，\nHUD 上的位置会实时变化。")
        tvInfo.text = sb.toString()
    }

    override fun onResume() {
        super.onResume()
        updateSelectionHint()
        HudLayoutConfig.applyToHud()
        canvas.refresh()
        showInfo()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private companion object {
        const val TAG = "HudLayoutEditor"
    }
}
