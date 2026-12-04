package com.fkdeepal.tools.ext.ui.hud

import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.fkdeepal.tools.ext.R
import com.fkdeepal.tools.ext.utils.HudLayoutConfig
import timber.log.Timber

/**
 * "投屏区域"可视化编辑器。
 *
 * 左侧画布按当前投屏目标屏的真实分辨率等比铺满，元素与 HUD 上一一对应；
 * 拖动即改偏移 → [HudLayoutConfig.applyToHud] 让 HUD 实时跟随。
 * 右侧为每个元素提供：显示开关 + 缩放滑块。
 */
class HudLayoutEditorActivity : AppCompatActivity() {

    private lateinit var canvas: HudLayoutCanvas
    private lateinit var tvInfo: TextView
    private lateinit var elementControls: LinearLayout

    /** 元素 key → 显示开关 */
    private val visibleChecks = mutableMapOf<String, CheckBox>()
    /** 元素 key → 缩放滑块 */
    private val scaleSeekBars = mutableMapOf<String, SeekBar>()
    /** 元素 key → 缩放数值文字 */
    private val scaleValueTexts = mutableMapOf<String, TextView>()

    companion object {
        private const val TAG = "HudLayoutEditor"
        /** 缩放滑块：0~100 对应 50%~200%，中间 50 对应 100% */
        private const val SCALE_MIN = 0.5f
        private const val SCALE_MAX = 2.0f
        private const val SCALE_PROGRESS_MAX = 150
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_hud_layout_editor)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        canvas = findViewById(R.id.hudCanvas)
        tvInfo = findViewById(R.id.tvInfo)
        elementControls = findViewById(R.id.elementControls)

        // 目标屏：优先设置里选的 ID；没选则用当前正在投屏的那块；都没有就提示先选屏（不臆造分辨率）
        val screenSize = HudLayoutConfig.resolveScreenSize(this)
        val hasTarget = screenSize != null
        val areaW = screenSize?.first ?: 1280
        val areaH = screenSize?.second ?: 720
        if (hasTarget) {
            HudLayoutConfig.setAreaSize(this, areaW, areaH)
        }
        canvas.setArea(areaW, areaH, hasTarget)

        buildElementControls()

        canvas.onSelectionChanged = {
            updateSelectionHint()
            showInfo()
        }

        canvas.onElementMoved = { _, _, _ ->
            HudLayoutConfig.applyToHud()
            showInfo()
        }

        findViewById<Button>(R.id.btnResetSelected).setOnClickListener {
            HudLayoutConfig.reset(this, canvas.selectedKey)
            HudLayoutConfig.applyToHud()
            canvas.refresh()
            refreshControlStates()
            showInfo()
        }

        findViewById<Button>(R.id.btnResetAll).setOnClickListener {
            HudLayoutConfig.resetAll(this)
            HudLayoutConfig.applyToHud()
            canvas.refresh()
            refreshControlStates()
            showInfo()
        }

        findViewById<Button>(R.id.btnStepUp).setOnClickListener { nudge(0, -1) }
        findViewById<Button>(R.id.btnStepDown).setOnClickListener { nudge(0, 1) }
        findViewById<Button>(R.id.btnStepLeft).setOnClickListener { nudge(-1, 0) }
        findViewById<Button>(R.id.btnStepRight).setOnClickListener { nudge(1, 0) }

        showInfo()
        Timber.tag(TAG).i(
            "投屏区域编辑器打开，目标屏 " +
                (screenSize?.let { "${it.first}x${it.second}" } ?: "未选择")
        )
    }

    /** 为五个元素各生成一行：标题 + 可见开关 + 缩放滑块 + 数值 */
    private fun buildElementControls() {
        HudLayoutConfig.ALL_KEYS.forEach { key ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.VERTICAL
            row.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            row.setPadding(0, 14, 0, 14)

            // 第一行：开关 + 标题
            val topRow = LinearLayout(this)
            topRow.orientation = LinearLayout.HORIZONTAL
            topRow.gravity = android.view.Gravity.CENTER_VERTICAL

            val checkBox = CheckBox(this)
            // 深色主题下默认 tint 是深蓝，勾上的状态几乎看不见，这里改成高亮色
            checkBox.buttonTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.accent))
            checkBox.isChecked = HudLayoutConfig.isVisible(this, key)
            checkBox.setOnCheckedChangeListener { _, checked ->
                HudLayoutConfig.setVisible(this, key, checked)
                HudLayoutConfig.applyToHud()
                canvas.refresh()
                showInfo()
            }

            val title = TextView(this)
            title.text = HudLayoutConfig.label(key)
            title.setTextColor(getColor(R.color.text_title))
            title.textSize = 15f
            title.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )

            topRow.addView(checkBox)
            topRow.addView(title)

            // 第二行：缩放滑块 + 数值
            val seekBar = SeekBar(this)
            seekBar.max = SCALE_PROGRESS_MAX
            seekBar.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val scale = progressToScale(progress)
                    scaleValueTexts[key]?.text = "${(scale * 100).toInt()}%"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val progress = seekBar?.progress ?: return
                    val scale = progressToScale(progress)
                    HudLayoutConfig.setScale(this@HudLayoutEditorActivity, key, scale)
                    HudLayoutConfig.applyToHud()
                    canvas.refresh()
                    showInfo()
                }
            })

            val value = TextView(this)
            value.setTextColor(getColor(R.color.text_body))
            value.textSize = 13f
            value.layoutParams = LinearLayout.LayoutParams(
                56,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            value.gravity = android.view.Gravity.CENTER

            val scaleRow = LinearLayout(this)
            scaleRow.orientation = LinearLayout.HORIZONTAL
            scaleRow.gravity = android.view.Gravity.CENTER_VERTICAL
            scaleRow.addView(seekBar)
            scaleRow.addView(value)

            row.addView(topRow)
            row.addView(scaleRow)
            elementControls.addView(row)

            scaleSeekBars[key] = seekBar
            scaleValueTexts[key] = value
            visibleChecks[key] = checkBox
        }
        refreshControlStates()
    }

    private fun refreshControlStates() {
        HudLayoutConfig.ALL_KEYS.forEach { key ->
            val scale = HudLayoutConfig.getScale(this, key)
            scaleSeekBars[key]?.progress = scaleToProgress(scale)
            scaleValueTexts[key]?.text = "${(scale * 100).toInt()}%"

            val cb = visibleChecks[key] ?: return@forEach
            cb.isChecked = HudLayoutConfig.isVisible(this, key)
        }
    }

    private fun progressToScale(progress: Int): Float {
        val ratio = progress.toFloat() / SCALE_PROGRESS_MAX
        return SCALE_MIN + ratio * (SCALE_MAX - SCALE_MIN)
    }

    private fun scaleToProgress(scale: Float): Int {
        val ratio = (scale - SCALE_MIN) / (SCALE_MAX - SCALE_MIN)
        return (ratio * SCALE_PROGRESS_MAX).toInt().coerceIn(0, SCALE_PROGRESS_MAX)
    }

    private fun nudge(dx: Int, dy: Int) {
        val o = HudLayoutConfig.getOffset(this, canvas.selectedKey)
        val (nx, ny) = canvas.clampOffset(canvas.selectedKey, o.x + dx, o.y + dy)
        HudLayoutConfig.setOffset(this, canvas.selectedKey, nx, ny)
        HudLayoutConfig.applyToHud()
        canvas.refresh()
        showInfo()
    }

    private fun updateSelectionHint() {
        supportActionBar?.subtitle = "已选：${HudLayoutConfig.label(canvas.selectedKey)}"
    }

    private fun showInfo() {
        val screenSize = HudLayoutConfig.resolveScreenSize(this)
        val sb = StringBuilder()
        if (screenSize == null) {
            sb.append("未选择投屏屏幕ID\n")
            sb.append("请先到 设置 → 投屏屏幕ID 选一块屏，\n或先启动一次投屏再回来。\n\n")
            tvInfo.text = sb.toString()
            return
        }
        sb.append("屏幕: ${screenSize.first} x ${screenSize.second}\n")
        sb.append("当前选中: ${HudLayoutConfig.label(canvas.selectedKey)}\n\n")
        HudLayoutConfig.ALL_KEYS.forEach { key ->
            val o = HudLayoutConfig.getOffset(this, key)
            val scale = HudLayoutConfig.getScale(this, key)
            val visible = HudLayoutConfig.isVisible(this, key)
            val mark = if (key == canvas.selectedKey) "▶ " else "   "
            sb.append("$mark${HudLayoutConfig.label(key)}: (${o.x}, ${o.y}) " +
                    "${(scale * 100).toInt()}% ${if (visible) "显示" else "隐藏"}\n")
        }
        sb.append("\n按住画布里的方块直接拖动，\nHUD 上的位置会实时变化。")
        tvInfo.text = sb.toString()
    }

    override fun onResume() {
        super.onResume()
        updateSelectionHint()
        HudLayoutConfig.applyToHud()
        canvas.refresh()
        refreshControlStates()
        showInfo()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
