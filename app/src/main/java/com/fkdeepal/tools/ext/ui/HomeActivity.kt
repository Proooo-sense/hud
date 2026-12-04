package com.fkdeepal.tools.ext.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.fkdeepal.tools.ext.AmapFloatManager
import com.fkdeepal.tools.ext.R
import com.fkdeepal.tools.ext.service.HudWatchService
import com.fkdeepal.tools.ext.ui.hud.HudLayoutEditorActivity
import com.fkdeepal.tools.ext.ui.log.LogFileListActivity
import com.fkdeepal.tools.ext.ui.setting.SettingActivity
import com.fkdeepal.tools.ext.ui.test.TestActivity
import com.fkdeepal.tools.ext.ui.video.HudVideoActivity
import com.fkdeepal.tools.ext.utils.AppUtils
import com.fkdeepal.tools.ext.utils.HudDisplayHelper
import com.fkdeepal.tools.ext.utils.HudLayoutConfig
import com.fkdeepal.tools.ext.utils.PreferenceUtils
import timber.log.Timber

class HomeActivity : AppCompatActivity() {

    private lateinit var switchAutoStart: Switch
    private lateinit var tvStatus: TextView
    private lateinit var tvLayoutEditorValue: TextView
    private lateinit var layoutDev: LinearLayout
    private val handler = Handler(Looper.getMainLooper())

    /** 本次进程是否已经尝试过自启动投屏（避免来回弹） */
    private var autoStartAttempted = false

    companion object {
        private const val TAG = "HomeActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Timber.tag(TAG).d("HomeActivity创建")
        setContentView(R.layout.activity_main)

        initViews()
        setupClickListeners()
        checkAutoStart()
    }

    override fun onResume() {
        super.onResume()
        Timber.tag(TAG).d("HomeActivity恢复")
        updateDevLayoutVisibility()
        refreshStatus()
        Timber.tag(TAG).i("屏幕列表:\n${HudDisplayHelper.displayBrief(this)}")
    }

    private fun initViews() {
        switchAutoStart = findViewById(R.id.switchAutoStart)
        tvStatus = findViewById(R.id.tvStatus)
        tvLayoutEditorValue = findViewById(R.id.tvLayoutEditorValue)
        layoutDev = findViewById(R.id.layoutDev)

        switchAutoStart.isChecked = PreferenceUtils.isAutoStartEnabled(this)
        updateDevLayoutVisibility()

        findViewById<TextView>(R.id.tvBuildTime)?.text = runCatching {
            "build " + android.text.format.DateFormat.format(
                "yyyyMMdd", com.fkdeepal.tools.ext.BuildConfig.BUILD_TIME_MILLIS
            )
        }.getOrDefault("")
    }

    private fun updateDevLayoutVisibility() {
        layoutDev.visibility = if (AppUtils.isDebug) LinearLayout.VISIBLE else LinearLayout.GONE
    }

    /** 刷新顶部状态：是否已投屏 / HUD 屏在不在 / 投屏区域尺寸 */
    private fun refreshStatus() {
        val hud = HudDisplayHelper.findHudDisplay(this)
        val showing = AmapFloatManager.isShowing()
        val screenSize = HudLayoutConfig.resolveScreenSize(this)
        val area = if (screenSize != null) {
            HudLayoutConfig.setAreaSize(this, screenSize.first, screenSize.second)
            "${screenSize.first}x${screenSize.second}"
        } else {
            "${HudLayoutConfig.getAreaWidth(this)}x${HudLayoutConfig.getAreaHeight(this)}"
        }
        tvLayoutEditorValue.text = "$area · 拖动调整"

        val sb = StringBuilder()
        when {
            showing && hud != null -> {
                sb.append("● 正在投屏\n")
                sb.append("HUD 屏: #${hud.displayId} ${hud.width}x${hud.height}")
            }
            hud != null -> {
                sb.append("● 待启动\n")
                sb.append("HUD 屏: #${hud.displayId} ${hud.width}x${hud.height}")
            }
            else -> {
                sb.append("● 未找到 HUD 屏\n")
                sb.append("当前只有 ${HudDisplayHelper.listDisplays(this).size} 块屏，")
                sb.append("点「测试页面 → 获取屏幕数据」查看详情")
            }
        }
        tvStatus.text = sb.toString()
    }

    private fun setupClickListeners() {
        switchAutoStart.setOnCheckedChangeListener { _, isChecked ->
            Timber.tag(TAG).i("自启动开关状态变更: $isChecked")
            PreferenceUtils.setAutoStartEnabled(this, isChecked)
            // 重新打开自启动时允许再次尝试
            if (isChecked) autoStartAttempted = false
        }

        findViewById<Button>(R.id.btnNaviHud).setOnClickListener {
            Timber.tag(TAG).i("点击启动投屏")
            startHudDisplayActivity(false)
        }

        findViewById<Button>(R.id.btnNaviHudClose).setOnClickListener {
            Timber.tag(TAG).i("点击停止投屏")
            HudDisplayActivity.closeHud(this)
            handler.postDelayed({ refreshStatus() }, 300)
        }

        findViewById<LinearLayout>(R.id.itemLayoutEditor)?.setOnClickListener {
            startActivity(Intent(this, HudLayoutEditorActivity::class.java))
        }

        findViewById<LinearLayout>(R.id.itemSetting)?.setOnClickListener {
            startActivity(Intent(this, SettingActivity::class.java))
        }

        findViewById<LinearLayout>(R.id.itemVideo)?.setOnClickListener {
            startActivity(Intent(this, HudVideoActivity::class.java))
        }

        findViewById<LinearLayout>(R.id.itemTest)?.setOnClickListener {
            startActivity(Intent(this, TestActivity::class.java))
        }

        findViewById<LinearLayout>(R.id.itemLog)?.setOnClickListener {
            startActivity(Intent(this, LogFileListActivity::class.java))
        }
    }

    /**
     * 自启动逻辑（本次已重写）：
     *
     * 旧逻辑的问题：每次进 HomeActivity 只要"自启动开着 + HUD 服务没在跑"就跳转，
     * 然后 finish() 自己 —— 于是每次打开 App 都过几秒自动关闭。
     *
     * 新逻辑：
     * 1. 只在**本次进程首次进入**且**确实还没投屏**时才尝试（autoStartAttempted 兜底）；
     * 2. 已经在投屏（AmapFloatManager.isShowing()）→ 什么都不做，也不关闭界面；
     * 3. 投屏**成功**才 finish() 回到桌面；失败就留在界面并提示，不再"自己消失"。
     */
    private fun checkAutoStart() {
        if (autoStartAttempted) {
            Timber.tag(TAG).d("本次进程已尝试过自启动，跳过")
            return
        }
        if (!PreferenceUtils.isAutoStartEnabled(this)) {
            Timber.tag(TAG).d("自启动未开启")
            return
        }
        if (AmapFloatManager.isShowing()) {
            Timber.tag(TAG).i("已经在投屏，不再自动启动")
            return
        }

        autoStartAttempted = true
        Timber.tag(TAG).i("满足自启动条件，准备投屏")
        handler.postDelayed({ startHudDisplayActivity(true) }, 800)
    }

    private fun startHudDisplayActivity(isAutoStart: Boolean) {
        Timber.tag(TAG).d("启动投屏 - 自启动: $isAutoStart")
        if (!Settings.canDrawOverlays(this)) {
            Timber.tag(TAG).w("缺少悬浮窗权限")
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_LONG).show()
            return
        }

        PreferenceUtils.setAutoStartMode(this, isAutoStart)
        HudWatchService.start(this)

        val ok = HudDisplayHelper.startHud(this, isAutoStart)
        Timber.tag(TAG).i("启动投屏结果: $ok / ${HudDisplayHelper.lastResult}")

        if (isAutoStart) {
            // 只有真正投屏成功才退到桌面；失败就留在界面
            if (ok) {
                Timber.tag(TAG).i("自启动投屏成功，回到桌面")
                handler.postDelayed({ finish() }, 400)
            } else {
                Toast.makeText(
                    this,
                    "未能自动投屏：${HudDisplayHelper.lastResult}",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            Toast.makeText(
                this,
                if (ok) "已开始投屏" else "投屏失败：${HudDisplayHelper.lastResult}",
                Toast.LENGTH_SHORT
            ).show()
        }
        handler.postDelayed({ refreshStatus() }, 500)
    }

    override fun onDestroy() {
        super.onDestroy()
        Timber.tag(TAG).d("HomeActivity销毁")
        handler.removeCallbacksAndMessages(null)
    }
}
